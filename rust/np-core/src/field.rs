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

/// The uid of bytes whose app is still being asked for.
pub const ASKING_UID: i32 = -2;
/// Apps per second in [`Second::top`].
pub const TOP_APPS: usize = 3;
/// Seconds kept for Kotlin; older ones are dropped (and counted) if it stops taking them.
pub const KEEP_SECONDS: usize = 1200;
/// At most one RTT sample per flow per this many ms.
pub const SAMPLE_EVERY_MS: u64 = 1000;

/// The kernel's RTT for one TCP socket, in µs: smoothed, and the lowest seen on this connection.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Rtt {
    pub rtt_us: u32,
    pub min_rtt_us: u32,
}

/// `getsockopt(TCP_INFO)`. The struct is read as bytes (libc has no `tcp_info` for Android):
/// `tcpi_rtt` at 68, `tcpi_min_rtt` at 148 (Linux 4.6). None if the call fails or the kernel's
/// struct is too short to have both, or if it has no RTT yet.
pub fn tcp_rtt(fd: RawFd) -> Option<Rtt> {
    const RTT_AT: usize = 68;
    const MIN_RTT_AT: usize = 148;
    let mut buf = [0u32; 64];
    let mut len = std::mem::size_of_val(&buf) as libc::socklen_t;
    // SAFETY: the kernel writes at most `len` bytes into `buf`.
    let r = unsafe { libc::getsockopt(fd, libc::IPPROTO_TCP, libc::TCP_INFO, buf.as_mut_ptr().cast(), &mut len) };
    if r != 0 || (len as usize) < MIN_RTT_AT + 4 {
        return None;
    }
    let rtt = Rtt { rtt_us: buf[RTT_AT / 4], min_rtt_us: buf[MIN_RTT_AT / 4] };
    (rtt.rtt_us > 0).then_some(rtt)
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

/// Builds the current [`Second`] on the loop's thread. A second is handed over when the first
/// event of a later one comes, so the last second before a quiet spell waits until then.
#[derive(Debug, Default)]
pub struct Recorder {
    sec: Option<u64>,
    at_ms: u64,
    down: u64,
    up: u64,
    apps: HashMap<i32, (u64, u64)>,
    /// (rtt, min_rtt, uid)
    rtts: Vec<(u32, u32, i32)>,
}

impl Recorder {
    fn at(&mut self, now: u64, log: &SecondLog) {
        let sec = now / 1000;
        if self.sec == Some(sec) {
            return;
        }
        if self.sec.is_some() {
            log.push(self.finish());
        }
        self.sec = Some(sec);
        self.at_ms = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64);
    }

    pub fn bytes(&mut self, now: u64, uid: i32, down: bool, n: u64, log: &SecondLog) {
        self.at(now, log);
        let a = self.apps.entry(uid).or_default();
        if down {
            self.down += n;
            a.0 += n;
        } else {
            self.up += n;
            a.1 += n;
        }
    }

    pub fn rtt(&mut self, now: u64, uid: i32, r: Rtt, log: &SecondLog) {
        self.at(now, log);
        self.rtts.push((r.rtt_us, r.min_rtt_us, uid));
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
        s
    }
}

#[cfg(test)]
mod tests {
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
        r.rtt(1900, 10200, Rtt { rtt_us: 80_000, min_rtt_us: 30_000 }, &log);
        r.rtt(1900, 10100, Rtt { rtt_us: 400_000, min_rtt_us: 40_000 }, &log);
        r.rtt(1900, 10100, Rtt { rtt_us: 90_000, min_rtt_us: 0 }, &log);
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
        let r = tcp_rtt(c.as_raw_fd()).expect("loopback has an RTT");
        assert!(r.rtt_us > 0 && r.rtt_us < 1_000_000, "{r:?}");
        assert!(r.min_rtt_us > 0, "{r:?}");
        assert_eq!(tcp_rtt(-1), None);
    }
}
