//! Whose turn it is (M5). On a slow link the queue that hurts is the one before the phone (the
//! cell, the shared Wi-Fi): a download or upload fills it and every other app's packets wait
//! behind. The scheduler keeps that queue short by sending and taking a little less than the
//! link carries, and decides who gives way: apps in tier Utama never wait (their bytes still
//! count), Biasa goes before Latar.
//!
//! One [`Lane`] per direction. Its target rate is set from the queueing delay: until a first
//! cut as the estimator sees it ([`crate::estimator`]), after it as small pings see it
//! ([`crate::probe`]); once flows are held back the kernel's RTTs of them measure our own
//! pacing, not the link: a queue above [`QUEUE_HIGH_MS`] while bulk traffic (Biasa and
//! Latar) went that way cuts the target below what got through (to half for a deep queue, so
//! it drains quickly); once the queue is down again the target goes back to 90% of that and
//! then probes upward 5% a second while flows are held back. Until a first queue is seen
//! nothing is limited.
//!
//! The target is spent through token buckets: one for all traffic of the lane, one more for
//! Latar, whose rate is a tenth of the target while Biasa traffic is about. TCP is held back
//! through tunnel-core's read and write budgets (the server and the app slow down by
//! themselves); datagrams from servers over the budget are dropped, so QUIC slows down too.

/// A queue this deep (ms over the lowest RTT) means the link is full: cut. On a slow link at
/// least the time [`QUEUE_PACKETS`] full packets take at the target rate (three take 140 ms
/// at 256 kbit/s), which a ping behind a burst waits anyway.
pub const QUEUE_HIGH_MS: u32 = 100;
const QUEUE_PACKETS: f64 = 3.0;
/// Below 2/5 of the high mark the queue is drained: back to the last good rate, and probe.
/// Over four times it is deep: cut to half, not to 85%.
/// No second cut within this long of a cut: the queue takes a while to drain, and the
/// estimator's delay lags a second or two.
const CUT_HOLD_MS: u64 = 2500;
/// The lowest target, bytes/s (16 kbit/s): enough to keep connections from timing out.
pub const MIN_RATE: f64 = 2000.0;
/// Bulk traffic below this in a second is not a reason to cut.
const BULK_BYTES: u64 = 2000;
/// A bucket holds at most this long of its rate (and at least [`MIN_BURST`]): small bursts
/// keep the queue short.
const BURST_S: f64 = 0.1;
const MIN_BURST: f64 = 3000.0;
/// Latar's share of the target while Biasa traffic is about.
const LATAR_SHARE: f64 = 0.1;
/// Biasa counts as about this long after its last byte.
const BIASA_ACTIVE_MS: u64 = 1000;
/// A budget below this (about a segment) is no budget: wait for more.
const MIN_GRANT: usize = 1500;

/// An app's tier: Utama (communication, games: never held), Biasa, Latar (gives way to
/// everything else).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default, uniffi::Enum)]
pub enum Tier {
    Utama,
    #[default]
    Biasa,
    Latar,
}

#[derive(Debug, Clone, Copy, Default)]
struct Bucket {
    tokens: f64,
    rate: f64,
    at: u64,
}

impl Bucket {
    fn burst(&self) -> f64 {
        (self.rate * BURST_S).max(MIN_BURST)
    }

    fn refill(&mut self, now: u64) {
        let dt = now.saturating_sub(self.at) as f64 / 1000.0;
        self.at = now;
        self.tokens = (self.tokens + self.rate * dt).min(self.burst());
    }

    /// Spent, possibly into debt (a read can return more than asked, Utama takes what it
    /// needs); the debt is capped so it is paid off within a second.
    fn spend(&mut self, n: u64) {
        self.tokens = (self.tokens - n as f64).max(-self.rate);
    }

    /// Ms until it holds `need` tokens.
    fn ms_until(&self, need: f64) -> u64 {
        if self.tokens >= need || self.rate <= 0.0 {
            0
        } else {
            ((need - self.tokens) / self.rate * 1000.0).ceil() as u64
        }
    }
}

/// One direction's schedule.
#[derive(Debug, Clone, Default)]
pub struct Lane {
    /// The target rate in bytes/s; None: not limiting.
    target: Option<f64>,
    /// 90% of what got through before the last cut: where to go back once the queue drained.
    good: f64,
    last_cut: Option<u64>,
    total: Bucket,
    latar: Bucket,
    biasa_until: u64,
    /// This second's bytes of Biasa and Latar, and whether a flow was held back.
    bulk: u64,
    held: bool,
    /// When a flow was last held back.
    held_at: Option<u64>,
}

impl Lane {
    pub fn target(&self) -> Option<f64> {
        self.target
    }

    fn set_target(&mut self, t: f64, now: u64) {
        let t = t.max(MIN_RATE);
        self.total.refill(now);
        self.latar.refill(now);
        if self.target.is_none() {
            self.total = Bucket { tokens: 0.0, rate: t, at: now };
            self.latar = Bucket { tokens: 0.0, rate: t, at: now };
        }
        self.target = Some(t);
        self.total.rate = t;
    }

    /// How many bytes a flow of `tier` may move now.
    pub fn budget(&mut self, tier: Tier, now: u64) -> usize {
        if tier == Tier::Utama || self.target.is_none() {
            return usize::MAX;
        }
        self.total.refill(now);
        let mut t = self.total.tokens;
        if tier == Tier::Latar {
            self.latar.rate = self.total.rate * if now < self.biasa_until { LATAR_SHARE } else { 1.0 };
            self.latar.refill(now);
            t = t.min(self.latar.tokens);
        }
        if t < MIN_GRANT as f64 {
            self.held = true;
            self.held_at = Some(now);
            0
        } else {
            t as usize
        }
    }

    /// Bytes that went through for a flow of `tier`.
    pub fn spend(&mut self, tier: Tier, n: u64, now: u64) {
        match tier {
            Tier::Utama => {}
            Tier::Biasa => {
                self.bulk += n;
                self.biasa_until = now + BIASA_ACTIVE_MS;
            }
            Tier::Latar => {
                self.bulk += n;
                if self.target.is_some() {
                    self.latar.refill(now);
                    self.latar.spend(n);
                }
            }
        }
        if self.target.is_some() {
            self.total.refill(now);
            self.total.spend(n);
        }
    }

    /// Ms until a held flow may move again, if one waits.
    pub fn wake_in_ms(&self, now: u64) -> Option<u64> {
        let waiting = self.target.is_some() && self.held_at.is_some_and(|at| now < at + 1000);
        waiting.then(|| self.total.ms_until(MIN_GRANT as f64).clamp(5, 200))
    }

    /// Once a second: what got through this way (bytes) and the queueing delay now (None: not
    /// known, nothing changes).
    pub fn second(&mut self, rate: u64, queue_ms: Option<u32>, now: u64) {
        let (bulk, held) = (std::mem::take(&mut self.bulk), std::mem::take(&mut self.held));
        let Some(queue_ms) = queue_ms else { return };
        let rate_now = self.target.unwrap_or(rate as f64).max(MIN_RATE);
        let high = QUEUE_HIGH_MS.max((QUEUE_PACKETS * 1500.0 / rate_now * 1000.0) as u32);
        let (low, deep) = (high * 2 / 5, high * 4);
        let cut_ok = self.last_cut.is_none_or(|at| now >= at + CUT_HOLD_MS);
        if queue_ms > high && bulk >= BULK_BYTES && cut_ok {
            let through = (rate as f64).max(MIN_RATE);
            // What got through is about the link's rate: a little less keeps the queue short.
            let base = self.target.map_or(through, |t| t.min(through.max(t * 0.5)));
            self.good = base * 0.9;
            self.set_target(base * if queue_ms > deep { 0.5 } else { 0.85 }, now);
            self.last_cut = Some(now);
        } else if let Some(t) = self.target
            && queue_ms < low
        {
            if t < self.good {
                self.set_target(self.good, now);
            } else if held {
                // Held back without a queue: maybe the link got faster.
                self.set_target(t * 1.05, now);
            }
        }
    }

    /// The network changed: nothing known.
    pub fn reset(&mut self) {
        *self = Lane::default();
    }
}

/// Both directions.
#[derive(Debug, Clone, Default)]
pub struct Scheduler {
    pub down: Lane,
    pub up: Lane,
}

impl Scheduler {
    pub fn wake_in_ms(&self, now: u64) -> Option<u64> {
        match (self.down.wake_in_ms(now), self.up.wake_in_ms(now)) {
            (Some(a), Some(b)) => Some(a.min(b)),
            (a, b) => a.or(b),
        }
    }

    pub fn reset(&mut self) {
        self.down.reset();
        self.up.reset();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A bottleneck of `cap` bytes/s with a deep buffer, and a bulk flow of `tier` that always
    /// wants more: each 10 ms the flow moves what the lane allows (at most what fits a fast
    /// server), the link serves `cap`. Returns (got through per second, queue ms) for each
    /// second.
    fn run(lane: &mut Lane, cap: f64, tier: Tier, seconds: u64, start: u64) -> Vec<(u64, u32)> {
        let mut queue = 0.0f64; // bytes waiting at the bottleneck
        let mut out = Vec::new();
        for s in 0..seconds {
            let mut through = 0u64;
            for tick in 0..100 {
                let now = start + s * 1000 + tick * 10;
                let want = 20_000usize; // a fast server: 2 MB/s
                let n = lane.budget(tier, now).min(want) as u64;
                lane.spend(tier, n, now);
                // The bottleneck's buffer holds two seconds; the rest is lost (TCP resends).
                queue = (queue + n as f64).min(cap * 2.0);
                let served = queue.min(cap / 100.0);
                queue -= served;
                through += served as u64;
            }
            let queue_ms = (queue / cap * 1000.0) as u32;
            lane.second(through, Some(queue_ms), start + (s + 1) * 1000);
            out.push((through, queue_ms));
        }
        out
    }

    #[test]
    fn a_bulk_download_keeps_the_queue_short_and_most_of_the_link() {
        const CAP: f64 = 32_000.0; // 256 kbit/s
        let mut lane = Lane::default();
        let secs = run(&mut lane, CAP, Tier::Latar, 40, 0);
        // The first seconds fill the queue (nothing known yet); then it drains and stays short.
        let tail = &secs[20..];
        let mut q: Vec<u32> = tail.iter().map(|s| s.1).collect();
        q.sort_unstable();
        let (median, worst) = (q[q.len() / 2], q[q.len() - 1]);
        let mean = tail.iter().map(|s| s.0).sum::<u64>() as f64 / tail.len() as f64;
        // The high mark at 256 kbit/s is 140 ms (three packets): a probe overshoots it briefly.
        assert!(median <= 60 && worst <= 250, "queue median {median}, worst {worst} ms: {secs:?}");
        assert!(mean >= CAP * 0.8, "{mean} B/s of {CAP}: {secs:?}");
    }

    #[test]
    fn utama_is_never_held_and_biasa_goes_before_latar() {
        let mut lane = Lane::default();
        assert_eq!(lane.budget(Tier::Latar, 0), usize::MAX, "nothing limited before a queue");
        lane.spend(Tier::Latar, 30_000, 500);
        lane.second(30_000, Some(900), 1000);
        let t = lane.target().unwrap();
        assert!((t - 15_000.0).abs() < 1.0, "a deep queue halves: {t}");
        assert_eq!(lane.budget(Tier::Utama, 1000), usize::MAX);
        // A second later the bucket is full: Biasa takes it, Latar then gets a tenth.
        assert!(lane.budget(Tier::Biasa, 2000) >= MIN_GRANT);
        lane.spend(Tier::Biasa, 3000, 2000);
        assert_eq!(lane.budget(Tier::Latar, 2000), 0, "Biasa spent the bucket");
        let mut latar = 0;
        let mut biasa = 0;
        for ms in (2010..4000).step_by(10) {
            let b = lane.budget(Tier::Biasa, ms).min(1500);
            lane.spend(Tier::Biasa, b as u64, ms);
            biasa += b;
            let l = lane.budget(Tier::Latar, ms).min(1500);
            lane.spend(Tier::Latar, l as u64, ms);
            latar += l;
        }
        assert!(latar * 5 < biasa, "Latar {latar}, Biasa {biasa}");
        assert!(lane.wake_in_ms(4000).is_some());
    }

    #[test]
    fn utama_traffic_alone_is_never_a_reason_to_cut() {
        let mut lane = Lane::default();
        lane.spend(Tier::Utama, 50_000, 500);
        lane.second(50_000, Some(2000), 1000);
        assert_eq!(lane.target(), None);
    }

    #[test]
    fn a_faster_link_is_found_by_probing() {
        let mut lane = Lane::default();
        run(&mut lane, 32_000.0, Tier::Biasa, 20, 0);
        let slow = lane.target().unwrap();
        run(&mut lane, 64_000.0, Tier::Biasa, 30, 20_000);
        let fast = lane.target().unwrap();
        assert!(fast > slow * 1.6, "{slow} -> {fast}");
    }
}
