//! The passive estimator (M4, docs/PLAN.md): how fast the link under the tunnel is, and whether
//! a queue is building in it, from the traffic that goes through anyway. No speed test.
//!
//! Each second it gets the bytes moved each way and the queueing delays TCP flows saw: the
//! kernel's RTT for a flow minus that flow's own lowest, so flows to near and far servers can be
//! mixed. From these:
//!
//! - **Rate** per direction: bytes in the last second, and an EWMA of it.
//! - **State**: idle (almost nothing for [`IDLE_SECONDS`]), congested (the median queueing delay
//!   over the last two seconds is above [`CONGESTED_MS`]), or active.
//! - **Capacity** per direction. While a queue is building the link is full, so what got
//!   through in such a second is the link's rate: the estimate is the median of those seconds
//!   over the last [`WINDOW_SECONDS`] (only seconds where this direction was busy), and the
//!   confidence grows with their number. Without any, the most that got through is only a
//!   lower bound, with confidence 0, and follows the window. A confident estimate is kept
//!   through quiet spells, until the network changes ([`Estimator::reset`]).

use std::collections::VecDeque;

/// Seconds kept for the capacity estimate.
pub const WINDOW_SECONDS: usize = 30;
/// Queueing delay (median over two seconds) above which the link counts as congested.
pub const CONGESTED_MS: u32 = 60;
/// Below this many bytes a second in both directions, a second is quiet.
pub const QUIET_BYTES: u64 = 1000;
/// Quiet seconds in a row before the link counts as idle.
pub const IDLE_SECONDS: u32 = 2;
/// A direction is busy in a second when it moved at least this much and half its recent best.
pub const BUSY_BYTES: u64 = 2000;
/// Congested seconds for full confidence (fewer: proportionally less).
pub const CONFIDENT_SECONDS: usize = 8;
/// Congested seconds needed before they replace the lower bound.
pub const MIN_CONGESTED_SECONDS: usize = 3;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, uniffi::Enum)]
pub enum LinkState {
    #[default]
    Idle,
    Active,
    Congested,
}

/// One second of traffic, as the estimator needs it.
#[derive(Debug, Clone, Default)]
pub struct Tick {
    pub down: u64,
    /// Upload: bytes the servers acknowledged (what really left), and bytes written to the
    /// sockets (only to tell whether the phone is uploading at all).
    pub up_acked: u64,
    pub up_written: u64,
    /// Queueing delays seen this second, µs.
    pub queue_us: Vec<u32>,
    /// Lowest RTT among this second's samples, µs (0: none).
    pub min_rtt_us: u32,
}

/// What the estimator says after a second.
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct Estimate {
    pub state: LinkState,
    /// Bytes per second: the last second, and its EWMA.
    pub rate_down: u64,
    pub rate_up: u64,
    pub ewma_down: u64,
    pub ewma_up: u64,
    /// Capacity, bytes per second (0: nothing known), and confidence 0–100.
    pub cap_down: u64,
    pub cap_up: u64,
    pub conf_down: u8,
    pub conf_up: u8,
    /// Median queueing delay over the last two seconds, ms (0 without samples).
    pub queue_ms: u32,
    /// The lowest RTT seen since the network changed, ms (0: none yet).
    pub base_rtt_ms: u32,
}

#[derive(Debug, Default)]
struct Dir {
    ewma: f64,
    /// (rate, congested) of the last seconds, oldest first.
    seconds: VecDeque<(u64, bool)>,
    cap: u64,
    conf: u8,
}

impl Dir {
    fn second(&mut self, rate: u64, congested: bool) {
        self.ewma = if self.seconds.is_empty() && self.ewma == 0.0 { rate as f64 } else { 0.7 * self.ewma + 0.3 * rate as f64 };
        if self.seconds.len() == WINDOW_SECONDS {
            self.seconds.pop_front();
        }
        self.seconds.push_back((rate, congested));
        let max = self.seconds.iter().map(|s| s.0).max().unwrap_or(0);
        let mut full: Vec<u64> =
            self.seconds.iter().filter(|&&(r, c)| c && r >= BUSY_BYTES).map(|s| s.0).collect();
        full.sort_unstable();
        // Congested seconds where this direction carried well under the rest (the queue was
        // the other direction's) are not about this one. Relative to the median, not the
        // maximum: one burst (data that waited in a buffer) must not hide the others.
        if let Some(&mid) = full.get(full.len() / 2) {
            full.retain(|&r| r * 2 >= mid);
        }
        if full.len() >= MIN_CONGESTED_SECONDS {
            self.cap = full[full.len() / 2];
            self.conf = (full.len().min(CONFIDENT_SECONDS) * 100 / CONFIDENT_SECONDS) as u8;
            // Two seconds or more well above it (one could be a burst): the link got faster.
            if self.seconds.iter().filter(|s| s.0 * 4 > self.cap * 5).count() >= 2 {
                self.cap = max;
                self.conf = 0;
                // The full seconds of before were about the slower link: no longer evidence.
                for s in self.seconds.iter_mut().filter(|s| s.0 * 2 < max) {
                    s.1 = false;
                }
            }
        } else if self.conf == 0 {
            // Never seen full: only the most that got through lately, a lower bound that may
            // go down again (it was another path, or the cell got worse).
            self.cap = max;
        } else if max > self.cap {
            // Faster than we were sure of: no longer sure.
            self.cap = max;
            self.conf = 0;
        }
    }
}

#[derive(Debug, Default)]
pub struct Estimator {
    down: Dir,
    up: Dir,
    /// Queueing delays of the previous second, for the two-second median.
    last_queue: Vec<u32>,
    /// The last second's verdict, kept through a busy second without any RTT sample.
    congested: bool,
    quiet: u32,
    base_rtt_us: u32,
    last: Estimate,
}

impl Estimator {
    /// The network changed: everything learnt was about the old one.
    pub fn reset(&mut self) {
        *self = Estimator::default();
    }

    pub fn estimate(&self) -> Estimate {
        self.last
    }

    pub fn second(&mut self, t: &Tick) -> Estimate {
        let mut q: Vec<u32> = self.last_queue.iter().chain(&t.queue_us).copied().collect();
        let busy = t.down + t.up_written.max(t.up_acked) >= QUIET_BYTES;
        let queue_ms = if q.is_empty() {
            // A busy second without samples: the queue is still what it was.
            if busy { self.last.queue_ms } else { 0 }
        } else {
            q.sort_unstable();
            q[(q.len() - 1) / 2] / 1000
        };
        self.last_queue.clone_from(&t.queue_us);
        if t.min_rtt_us > 0 && (self.base_rtt_us == 0 || t.min_rtt_us < self.base_rtt_us) {
            self.base_rtt_us = t.min_rtt_us;
        }
        let congested = if q.is_empty() { busy && self.congested } else { queue_ms > CONGESTED_MS };
        self.congested = congested;
        self.down.second(t.down, congested);
        self.up.second(t.up_acked, congested);
        if !busy {
            self.quiet = self.quiet.saturating_add(1);
        } else {
            self.quiet = 0;
        }
        let state = if self.quiet >= IDLE_SECONDS {
            LinkState::Idle
        } else if congested {
            LinkState::Congested
        } else {
            LinkState::Active
        };
        self.last = Estimate {
            state,
            rate_down: t.down,
            rate_up: t.up_acked,
            ewma_down: self.down.ewma as u64,
            ewma_up: self.up.ewma as u64,
            cap_down: self.down.cap,
            cap_up: self.up.cap,
            conf_down: self.down.conf,
            conf_up: self.up.conf,
            queue_ms,
            base_rtt_ms: self.base_rtt_us / 1000,
        };
        self.last
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A bottleneck of `cap` bytes/s with a deep buffer (bufferbloat), driven a second at a
    /// time: what is offered beyond the link's rate waits in the queue, and every flow's RTT
    /// grows by the time the queue takes to drain. Deterministic jitter of ±`jitter`% on what
    /// gets through each second (bursts, loss recovery).
    struct Link {
        cap: f64,
        queue: f64,
        jitter: f64,
        n: u64,
    }

    impl Link {
        fn new(cap: u64, jitter: f64) -> Self {
            Link { cap: cap as f64, queue: 0.0, jitter, n: 0 }
        }

        /// Offers `want` bytes this second; the tick a download of that size would give.
        fn down(&mut self, want: u64) -> Tick {
            self.n += 1;
            let wobble = 1.0 + self.jitter / 100.0 * (((self.n * 7919) % 21) as f64 / 10.0 - 1.0);
            self.queue += want as f64;
            let through = self.queue.min(self.cap * wobble);
            self.queue -= through;
            let queue_us = (self.queue / self.cap * 1e6) as u32;
            let samples = if want > 0 || through > 0.0 { vec![queue_us + 2000, queue_us] } else { vec![] };
            Tick { down: through as u64, queue_us: samples, min_rtt_us: 40_000, ..Tick::default() }
        }
    }

    fn run(e: &mut Estimator, link: &mut Link, want: u64, secs: usize) -> Estimate {
        let mut est = Estimate::default();
        for _ in 0..secs {
            est = e.second(&link.down(want));
        }
        est
    }

    fn within(got: u64, want: u64, pct: f64) -> bool {
        (got as f64 - want as f64).abs() <= want as f64 * pct / 100.0
    }

    #[test]
    fn a_bulk_download_finds_256_kbit_within_15_percent_in_10_seconds() {
        const CAP: u64 = 256_000 / 8;
        for jitter in [0.0, 10.0, 25.0] {
            let mut e = Estimator::default();
            let mut link = Link::new(CAP, jitter);
            // TCP offers more than the link takes: the queue grows.
            let est = run(&mut e, &mut link, CAP * 3 / 2, 10);
            assert_eq!(est.state, LinkState::Congested);
            assert!(within(est.cap_down, CAP, 15.0), "jitter {jitter}%: {} vs {CAP}", est.cap_down);
            assert!(est.conf_down >= 75, "{est:?}");
            assert_eq!(est.base_rtt_ms, 40);
        }
    }

    #[test]
    fn a_light_load_is_a_lower_bound_and_a_quiet_link_is_idle() {
        const CAP: u64 = 64_000;
        let mut e = Estimator::default();
        let mut link = Link::new(CAP, 0.0);
        let est = run(&mut e, &mut link, 10_000, 5);
        assert_eq!(est.state, LinkState::Active, "no queue: not congested");
        assert_eq!((est.cap_down, est.conf_down), (10_000, 0), "only what got through, unsure");

        // Then a bulk transfer finds the link, and the estimate stays through quiet seconds.
        run(&mut e, &mut link, CAP * 2, 15);
        let est = run(&mut e, &mut link, 0, 1);
        assert_ne!(est.state, LinkState::Idle, "one quiet second is not idle yet");
        // The queue drains: the link is busy until it is empty.
        let est = run(&mut e, &mut link, 0, 40);
        assert_eq!(est.state, LinkState::Idle);
        assert!(within(est.cap_down, CAP, 15.0) && est.conf_down > 0, "{est:?}");
        assert_eq!((est.rate_down, est.queue_ms), (0, 0));

        // A short burst slower than the known capacity does not lower it.
        let est = run(&mut e, &mut link, 5_000, 3);
        assert!(within(est.cap_down, CAP, 15.0), "{est:?}");
    }

    #[test]
    fn a_faster_link_than_known_raises_the_estimate() {
        let mut e = Estimator::default();
        let mut slow = Link::new(20_000, 0.0);
        run(&mut e, &mut slow, 40_000, 12);
        assert!(within(e.estimate().cap_down, 20_000, 5.0));
        // Same network, the cell got better: more gets through, without a queue at first.
        let mut fast = Link::new(100_000, 0.0);
        let est = run(&mut e, &mut fast, 60_000, 3);
        assert_eq!((est.cap_down, est.conf_down), (60_000, 0), "a new lower bound");
        let est = run(&mut e, &mut fast, 200_000, 12);
        assert!(within(est.cap_down, 100_000, 10.0) && est.conf_down >= 75, "{est:?}");
    }

    #[test]
    fn a_burst_at_the_start_does_not_delay_the_estimate() {
        const CAP: u64 = 32_000;
        let mut e = Estimator::default();
        // As on the phone: one second carries 270 KB that had waited in a buffer.
        e.second(&Tick { down: 270_000, queue_us: vec![500_000], ..Tick::default() });
        let mut link = Link::new(CAP, 10.0);
        let est = run(&mut e, &mut link, CAP * 3 / 2, 9);
        assert!(within(est.cap_down, CAP, 15.0) && est.conf_down > 0, "{est:?}");
    }

    #[test]
    fn a_busy_second_without_samples_keeps_the_state() {
        let mut e = Estimator::default();
        e.second(&Tick { down: 30_000, queue_us: vec![800_000], ..Tick::default() });
        assert_eq!(e.second(&Tick { down: 30_000, ..Tick::default() }).state, LinkState::Congested, "two-second median");
        let carried = e.second(&Tick { down: 30_000, ..Tick::default() });
        assert_eq!((carried.state, carried.queue_ms), (LinkState::Congested, 800), "carried over");
        assert_eq!(e.second(&Tick { down: 30_000, queue_us: vec![1000], ..Tick::default() }).state, LinkState::Active);
    }

    #[test]
    fn an_unsure_lower_bound_follows_the_window() {
        let mut e = Estimator::default();
        let mut lan = Link::new(10_000_000, 0.0);
        run(&mut e, &mut lan, 8_000_000, 5);
        assert_eq!(e.estimate().cap_down, 8_000_000);
        let mut slow = Link::new(100_000, 0.0);
        let est = run(&mut e, &mut slow, 50_000, WINDOW_SECONDS);
        assert_eq!((est.cap_down, est.conf_down), (50_000, 0), "the old bound is gone with its window");
    }

    #[test]
    fn upload_capacity_comes_from_acknowledged_bytes() {
        let mut e = Estimator::default();
        let mut est = Estimate::default();
        for _ in 0..10 {
            // A backup writes 200 KB a second into its socket; 16 KB a second are acknowledged
            // and the queue (in the uplink) adds 900 ms.
            est = e.second(&Tick { up_acked: 16_000, up_written: 200_000, queue_us: vec![900_000], ..Tick::default() });
        }
        assert_eq!(est.state, LinkState::Congested);
        assert_eq!((est.cap_up, est.conf_up), (16_000, 100));
        assert_eq!(est.cap_down, 0);
        e.reset();
        assert_eq!(e.estimate(), Estimate::default());
    }
}
