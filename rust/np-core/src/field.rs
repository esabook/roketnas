//! Field logging for M2.5 (docs/PLAN.md): does the phone make its own congestion? Each second
//! with traffic becomes one [`Second`]: the bytes, the apps that moved the most, and the upstream
//! RTT that TCP flows saw (`TCP_INFO`). Kotlin takes them a few times a second, adds what only
//! it knows (the app on screen, the network, the screen) and writes them to the field log.
//!
//! RTT comes from the kernel's smoothed estimate of each upstream socket. It only moves when the
//! socket's own data is acknowledged, so a flow is sampled only when it has written something
//! since its last sample (a request then its answer, or an upload going on), at most once a
//! second: a pure download keeps an old estimate that says nothing about now.

use std::collections::{HashMap, VecDeque};
use std::os::fd::RawFd;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

use crate::estimator::{Estimate, Estimator, LinkState, Tick};

/// The uid of bytes whose app is still being asked for.
pub const ASKING_UID: i32 = -2;
/// Apps per second in [`Second::top`].
pub const TOP_APPS: usize = 3;
/// Seconds kept for Kotlin; older ones are dropped (and counted) if it stops taking them.
pub const KEEP_SECONDS: usize = 1200;
/// At most one RTT sample per flow per this many ms.
pub const SAMPLE_EVERY_MS: u64 = 1000;

/// What the kernel knows about one TCP socket (`TCP_INFO`), the parts the hooks use.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct TcpSample {
    /// Smoothed RTT and the lowest seen on this connection, µs: measured on our own data, so
    /// only fresh while we send. `min_rtt_us` is 0 on a kernel older than 4.6.
    pub rtt_us: u32,
    pub min_rtt_us: u32,
    /// The receiver's RTT estimate, µs (0: none yet): fresh while data comes in.
    pub rcv_rtt_us: u32,
    /// Bytes the server acknowledged so far (None on a kernel older than 4.1), and segments
    /// sent but not yet acknowledged.
    pub bytes_acked: Option<u64>,
    pub unacked: u32,
}

#[cfg(test)]
thread_local! {
    /// Tests: the most of `tcp_info` the kernel hands out, as an older kernel's shorter struct.
    pub static TCP_INFO_LEN: std::cell::Cell<usize> = const { std::cell::Cell::new(256) };
}

/// `getsockopt(TCP_INFO)`, read as bytes (libc has no `tcp_info` for Android). The struct grew
/// with the kernel, and cheap phones run old ones: up to `tcpi_total_retrans` (104 bytes) it is
/// there since Linux 2.6, with `tcpi_unacked` at 24, `tcpi_rtt` at 68, `tcpi_rcv_rtt` at 92;
/// `tcpi_bytes_acked` at 120 came in 4.1, `tcpi_min_rtt` at 148 in 4.6. What a kernel lacks
/// is left out ([`TcpSample`]). None if the call fails or not even the oldest struct came.
pub fn tcp_info(fd: RawFd) -> Option<TcpSample> {
    let mut buf = [0u8; 256];
    #[cfg(not(test))]
    let mut len = buf.len() as libc::socklen_t;
    #[cfg(test)]
    let mut len = TCP_INFO_LEN.get() as libc::socklen_t;
    // SAFETY: the kernel writes at most `len` bytes into `buf`.
    let r = unsafe { libc::getsockopt(fd, libc::IPPROTO_TCP, libc::TCP_INFO, buf.as_mut_ptr().cast(), &mut len) };
    if r != 0 {
        return None;
    }
    parse_tcp_info(&buf[..(len as usize).min(buf.len())])
}

fn parse_tcp_info(buf: &[u8]) -> Option<TcpSample> {
    const OLDEST: usize = 104;
    const UNACKED_AT: usize = 24;
    const RTT_AT: usize = 68;
    const RCV_RTT_AT: usize = 92;
    const ACKED_AT: usize = 120;
    const MIN_RTT_AT: usize = 148;
    if buf.len() < OLDEST {
        return None;
    }
    let u32_at = |at: usize| buf.get(at..at + 4).map_or(0, |b| u32::from_ne_bytes(b.try_into().unwrap()));
    Some(TcpSample {
        rtt_us: u32_at(RTT_AT),
        min_rtt_us: u32_at(MIN_RTT_AT),
        rcv_rtt_us: u32_at(RCV_RTT_AT),
        bytes_acked: buf.get(ACKED_AT..ACKED_AT + 8).map(|b| u64::from_ne_bytes(b.try_into().unwrap())),
        unacked: u32_at(UNACKED_AT),
    })
}

/// Bytes in a TCP socket's send queue, sent or not, that its peer has not acknowledged yet
/// (`SIOCOUTQ`, in every kernel): with the bytes written, what was acknowledged where
/// `tcpi_bytes_acked` is missing.
pub fn send_queue(fd: RawFd) -> Option<u64> {
    let mut n: libc::c_int = 0;
    // SAFETY: TIOCOUTQ (SIOCOUTQ) writes one int.
    let r = unsafe { libc::ioctl(fd, libc::TIOCOUTQ as _, &mut n) };
    (r == 0 && n >= 0).then_some(n as u64)
}

/// One app's bytes in one second.
#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct AppSecond {
    /// -1: not identified; -2: still being asked for.
    pub uid: i32,
    pub bytes_down: u64,
    pub bytes_up: u64,
}

/// One second with traffic.
#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct Second {
    /// Wall clock (Unix ms) of the second's first event.
    pub at_ms: u64,
    pub bytes_down: u64,
    pub bytes_up: u64,
    /// The apps that moved the most (down + up), at most [`TOP_APPS`].
    pub top: Vec<AppSecond>,
    /// RTT samples taken this second (0: the RTT fields are 0).
    pub rtt_samples: u32,
    pub rtt_p50_us: u32,
    pub rtt_max_us: u32,
    /// The app whose flow saw [`Second::rtt_max_us`], and that flow's own lowest RTT.
    pub rtt_max_uid: i32,
    pub rtt_max_min_us: u32,
    /// The lowest `min_rtt` among this second's samples: the best path seen.
    pub min_rtt_us: u32,
    /// The estimator after this second (M4, [`crate::estimator`]): the link's state,
    /// capacity (bytes/s) and confidence (0–100) each way, and the queueing delay (ms).
    pub link: LinkState,
    pub cap_down: u64,
    pub cap_up: u64,
    pub conf_down: u8,
    pub conf_up: u8,
    pub queue_ms: u32,
}

/// Seconds waiting for Kotlin.
#[derive(Debug, Default)]
pub struct SecondLog {
    seconds: Mutex<VecDeque<Second>>,
    pub dropped: AtomicU64,
}

impl SecondLog {
    fn push(&self, s: Second) {
        let mut q = crate::engine::lock(&self.seconds);
        if q.len() >= KEEP_SECONDS {
            q.pop_front();
            self.dropped.fetch_add(1, Ordering::Relaxed);
        }
        q.push_back(s);
    }

    pub fn take(&self) -> Vec<Second> {
        crate::engine::lock(&self.seconds).drain(..).collect()
    }
}

/// Most quiet seconds fed to the estimator at once after a gap (enough to call it idle).
const MAX_GAP_SECONDS: u64 = 60;

/// Builds the current second on the loop's thread, and hands each finished one to the estimator
/// and (if anything happened in it) to the field log. A second is finished by the first event
/// or [`Recorder::tick`] of a later one.
#[derive(Debug, Default)]
pub struct Recorder {
    sec: Option<u64>,
    at_ms: u64,
    down: u64,
    up: u64,
    acked: u64,
    apps: HashMap<i32, (u64, u64)>,
    /// (rtt, min_rtt, uid)
    rtts: Vec<(u32, u32, i32)>,
    queue: Vec<u32>,
    /// Anything in the current second worth a row in the field log.
    any: bool,
    est: Estimator,
    rolled: bool,
}

impl Recorder {
    fn at(&mut self, now: u64, log: &SecondLog) {
        let sec = now / 1000;
        if self.sec == Some(sec) {
            return;
        }
        if let Some(last) = self.sec {
            let s = self.finish();
            if self.any {
                log.push(s);
            }
            for _ in 0..(sec.saturating_sub(last + 1)).min(MAX_GAP_SECONDS) {
                self.est.second(&Tick::default());
            }
            self.rolled = true;
        }
        self.any = false;
        self.sec = Some(sec);
        self.at_ms = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64);
    }

    /// Time passes: finishes the second if a later one has begun, even without traffic.
    pub fn tick(&mut self, now: u64, log: &SecondLog) {
        self.at(now, log);
    }

    /// Whether a second was finished (the estimate may have changed) since the last call.
    pub fn take_rolled(&mut self) -> bool {
        std::mem::take(&mut self.rolled)
    }

    pub fn estimate(&self) -> Estimate {
        self.est.estimate()
    }

    /// The network changed: the estimator starts over.
    pub fn reset_estimator(&mut self) {
        self.est.reset();
        self.rolled = true;
    }

    /// A queueing delay (a flow's RTT now minus its lowest), µs.
    pub fn queue(&mut self, now: u64, us: u32, log: &SecondLog) {
        self.at(now, log);
        self.queue.push(us);
    }

    /// Bytes servers acknowledged since the last call (upload that really left), counted in
    /// the current second: call it before anything of a later second.
    pub fn acked(&mut self, n: u64) {
        self.acked += n;
    }

    /// The second now being built (None before anything happened).
    pub fn second(&self) -> Option<u64> {
        self.sec
    }

    pub fn bytes(&mut self, now: u64, uid: i32, down: bool, n: u64, log: &SecondLog) {
        self.at(now, log);
        self.any = true;
        let a = self.apps.entry(uid).or_default();
        if down {
            self.down += n;
            a.0 += n;
        } else {
            self.up += n;
            a.1 += n;
        }
    }

    pub fn rtt(&mut self, now: u64, uid: i32, rtt_us: u32, min_rtt_us: u32, log: &SecondLog) {
        self.at(now, log);
        self.any = true;
        self.rtts.push((rtt_us, min_rtt_us, uid));
        if min_rtt_us > 0 {
            self.queue.push(rtt_us.saturating_sub(min_rtt_us));
        }
    }

    fn finish(&mut self) -> Second {
        let mut top: Vec<AppSecond> =
            self.apps.drain().map(|(uid, (d, u))| AppSecond { uid, bytes_down: d, bytes_up: u }).collect();
        top.sort_by_key(|a| (std::cmp::Reverse(a.bytes_down + a.bytes_up), a.uid));
        top.truncate(TOP_APPS);
        let mut s = Second {
            at_ms: self.at_ms,
            bytes_down: std::mem::take(&mut self.down),
            bytes_up: std::mem::take(&mut self.up),
            top,
            ..Second::default()
        };
        if !self.rtts.is_empty() {
            self.rtts.sort_unstable();
            let &(max, max_min, max_uid) = self.rtts.last().unwrap();
            s.rtt_samples = self.rtts.len() as u32;
            s.rtt_p50_us = self.rtts[(self.rtts.len() - 1) / 2].0;
            s.rtt_max_us = max;
            s.rtt_max_uid = max_uid;
            s.rtt_max_min_us = max_min;
            s.min_rtt_us = self.rtts.iter().map(|r| r.1).filter(|&m| m > 0).min().unwrap_or(0);
            self.rtts.clear();
        }
        let e = self.est.second(&Tick {
            down: s.bytes_down,
            up_acked: std::mem::take(&mut self.acked),
            up_written: s.bytes_up,
            queue_us: std::mem::take(&mut self.queue),
            min_rtt_us: s.min_rtt_us,
        });
        s.link = e.state;
        (s.cap_down, s.cap_up, s.conf_down, s.conf_up, s.queue_ms) = (e.cap_down, e.cap_up, e.conf_down, e.conf_up, e.queue_ms);
        s
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn tcp_info_of_every_kernel_age_is_read() {
        let mut b = [0u8; 152];
        b[68..72].copy_from_slice(&30_000u32.to_ne_bytes());
        b[120..128].copy_from_slice(&5000u64.to_ne_bytes());
        b[148..152].copy_from_slice(&20_000u32.to_ne_bytes());
        let t = super::parse_tcp_info(&b).unwrap();
        assert_eq!((t.rtt_us, t.min_rtt_us, t.bytes_acked), (30_000, 20_000, Some(5000)), "4.6+");
        let t = super::parse_tcp_info(&b[..144]).unwrap();
        assert_eq!((t.rtt_us, t.min_rtt_us, t.bytes_acked), (30_000, 0, Some(5000)), "4.1–4.5");
        let t = super::parse_tcp_info(&b[..104]).unwrap();
        assert_eq!((t.rtt_us, t.min_rtt_us, t.bytes_acked), (30_000, 0, None), "older");
        assert!(super::parse_tcp_info(&b[..100]).is_none());
    }

    use super::*;
    use std::net::{TcpListener, TcpStream};
    use std::os::fd::AsRawFd;

    #[test]
    fn seconds_roll_over_on_the_next_event() {
        let log = SecondLog::default();
        let mut r = Recorder::default();
        r.bytes(1000, 10100, true, 900, &log);
        r.bytes(1500, 10200, true, 50, &log);
        r.bytes(1600, 10200, false, 60, &log);
        r.bytes(1700, ASKING_UID, true, 1, &log);
        r.bytes(1800, 10300, true, 2, &log);
        r.rtt(1900, 10200, 80_000, 30_000, &log);
        r.rtt(1900, 10100, 400_000, 40_000, &log);
        r.rtt(1900, 10100, 90_000, 0, &log);
        assert!(log.take().is_empty(), "the second is not over");

        r.bytes(3200, 10100, true, 1, &log); // a quiet second between: no row for it
        let s = log.take();
        assert_eq!(s.len(), 1);
        let s = &s[0];
        assert_eq!((s.bytes_down, s.bytes_up), (953, 60));
        assert_eq!(
            s.top,
            [
                AppSecond { uid: 10100, bytes_down: 900, bytes_up: 0 },
                AppSecond { uid: 10200, bytes_down: 50, bytes_up: 60 },
                AppSecond { uid: 10300, bytes_down: 2, bytes_up: 0 },
            ],
            "the top three, the most first"
        );
        assert_eq!((s.rtt_samples, s.rtt_p50_us, s.rtt_max_us), (3, 90_000, 400_000));
        assert_eq!((s.rtt_max_uid, s.rtt_max_min_us, s.min_rtt_us), (10100, 40_000, 30_000));
        assert!(s.at_ms > 1_700_000_000_000, "wall clock");
        assert_eq!(s.queue_ms, 50, "the lower median of 50 and 360 ms (no min_rtt: no queue)");
        assert_eq!(s.link, LinkState::Active);
    }

    #[test]
    fn ticks_finish_quiet_seconds_for_the_estimator_only() {
        let log = SecondLog::default();
        let mut r = Recorder::default();
        r.bytes(1000, 1, true, 50_000, &log);
        r.tick(1500, &log);
        assert!(!r.take_rolled());
        r.tick(2100, &log);
        assert!(r.take_rolled());
        assert_eq!(r.estimate().state, LinkState::Active);
        r.tick(5000, &log); // seconds 2, 3 and 4 without anything
        assert_eq!(r.estimate().state, LinkState::Idle);
        assert_eq!(log.take().len(), 1, "quiet seconds are not logged");
    }

    #[test]
    fn an_old_second_is_dropped_when_nobody_takes_them() {
        let log = SecondLog::default();
        let mut r = Recorder::default();
        for t in 0..=KEEP_SECONDS as u64 + 5 {
            r.bytes(t * 1000, 1, true, t, &log);
        }
        let s = log.take();
        assert_eq!(s.len(), KEEP_SECONDS);
        assert_eq!(log.dropped.load(Ordering::Relaxed), 5);
        assert_eq!(s[0].bytes_down, 5, "the oldest go first");
    }

    #[test]
    fn tcp_info_has_the_rtt_of_a_connected_socket() {
        use std::io::{Read, Write};
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let mut c = TcpStream::connect(server.local_addr().unwrap()).unwrap();
        let (mut s, _) = server.accept().unwrap();
        c.write_all(b"ping").unwrap();
        let mut b = [0u8; 4];
        s.read_exact(&mut b).unwrap();
        s.write_all(b"pong").unwrap();
        c.read_exact(&mut b).unwrap();
        let r = tcp_info(c.as_raw_fd()).expect("a TCP socket");
        assert!(r.rtt_us > 0 && r.rtt_us < 1_000_000, "{r:?}");
        assert!(r.min_rtt_us > 0, "{r:?}");
        assert_eq!(r.bytes_acked, Some(4 + 1), "ping, and the SYN");
        assert_eq!(tcp_info(-1), None);
    }
}
