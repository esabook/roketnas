//! The engine Kotlin drives: tunnel-core's loop on its own thread, with Roketnas's stage
//! ([`crate::stage`]) and hooks ([`crate::hooks`]).

use crate::estimator::LinkState;
use crate::field::Second;
use crate::hooks::{CountingHooks, Counters, Resolve, UNKNOWN_UID, Wake};
use crate::policy::{Policy, Rules};
use crate::stage::PassThrough;
use std::os::fd::{FromRawFd, OwnedFd};
use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex, MutexGuard};
use std::sync::atomic::Ordering;
use std::thread::JoinHandle;
use tunnel_core::net::{Flow, Stack};
use tunnel_core::tunnel::{self, Network, Waker};

/// `VpnService.protect`, from Kotlin: keeps a socket of ours out of the tunnel.
#[uniffi::export(with_foreign)]
pub trait SocketProtector: Send + Sync {
    fn protect(&self, fd: i32) -> bool;
}

/// `ConnectivityManager.getConnectionOwnerUid`, from Kotlin: the uid of the app whose socket has
/// these two ends (the app's end as the app sees it), or -1. Called on the engine's thread once
/// per new flow, so it must be quick and must never throw.
#[uniffi::export(with_foreign)]
pub trait UidResolver: Send + Sync {
    /// `proto` is 6 (TCP) or 17 (UDP); addresses are 4 or 16 bytes.
    fn owner_uid(&self, proto: u8, local_ip: Vec<u8>, local_port: u16, remote_ip: Vec<u8>, remote_port: u16) -> i32;
}

fn ip_bytes(ip: std::net::IpAddr) -> Vec<u8> {
    match ip {
        std::net::IpAddr::V4(a) => a.octets().to_vec(),
        std::net::IpAddr::V6(a) => a.octets().to_vec(),
    }
}

#[derive(Debug, Clone, PartialEq, uniffi::Error)]
pub enum NpError {
    Io { reason: String },
    AlreadyRunning,
}

impl std::fmt::Display for NpError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            NpError::Io { reason } => write!(f, "I/O error: {reason}"),
            NpError::AlreadyRunning => f.write_str("engine already running"),
        }
    }
}

impl std::error::Error for NpError {}

impl From<std::io::Error> for NpError {
    fn from(e: std::io::Error) -> Self {
        NpError::Io { reason: e.to_string() }
    }
}

/// Everything the UI shows, in one call; at most 200 ms old while running.
#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct Snapshot {
    pub running: bool,
    /// IP packets and bytes through the TUN: from the network to the apps (in) and back (out).
    pub packets_in: u64,
    pub packets_out: u64,
    pub bytes_in: u64,
    pub bytes_out: u64,
    /// Payload read from servers and written to them.
    pub bytes_down: u64,
    pub bytes_up: u64,
    /// Open TCP connections and UDP associations, and flows since the start.
    pub tcp_open: u64,
    pub udp_open: u64,
    pub flows_total: u64,
    pub tun_write_errors: u64,
    /// Flows whose app was found and not (of those, UDP); time spent finding them (µs, in all
    /// and the slowest call).
    pub uid_known: u64,
    pub uid_unknown: u64,
    pub uid_unknown_udp: u64,
    pub uid_us_total: u64,
    pub uid_us_max: u64,
    /// Flows the policy blocked (refused, or reset when it changed).
    pub flows_blocked: u64,
    /// The estimator (M4), updated once a second: the link's state; rates (EWMA) and capacity
    /// each way in bytes/s, with confidence 0–100 (0: only a lower bound); queueing delay and
    /// the lowest RTT seen on this network, ms.
    pub link: LinkState,
    pub rate_down: u64,
    pub rate_up: u64,
    pub cap_down: u64,
    pub cap_up: u64,
    pub conf_down: u8,
    pub conf_up: u8,
    pub queue_ms: u32,
    pub base_rtt_ms: u32,
    /// The scheduler (M5): target rates in bytes/s (0: not limiting), and bytes of datagrams
    /// from servers it dropped.
    pub target_down: u64,
    pub target_up: u64,
    pub udp_dropped: u64,
    /// Bytes of datagrams from apps dropped, and QUIC flows of Latar apps sent to TCP.
    pub udp_dropped_up: u64,
    pub quic_to_tcp: u64,
    /// The queue as pings saw it in the last second (ms), -1: not probing.
    pub probe_queue_ms: i64,
    pub probe_rtt_ms: u64,
    pub probe_base_ms: u64,
    /// "Ping while busy" (M6): the median ping of the last second's probes, which go out only
    /// while bulk traffic moves; -1: none.
    pub busy_ping_ms: i64,
}

/// One app's traffic since the tunnel started.
#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct AppTraffic {
    /// -1 for flows whose app was not found.
    pub uid: i32,
    pub bytes_down: u64,
    pub bytes_up: u64,
    pub flows_total: u64,
    pub flows_open: u64,
    pub flows_blocked: u64,
    /// Held back now (M6): one of its Biasa or Latar flows wanted to move in the last 2 s while
    /// the scheduler limited that way.
    pub held: bool,
}

/// The snapshot of an engine that never ran, for Kotlin's initial state.
#[uniffi::export]
pub fn idle_snapshot() -> Snapshot {
    Snapshot::default()
}

#[derive(Default)]
pub(crate) struct Control {
    pub(crate) ipv6_upstream: Option<bool>,
    pub(crate) cut_all: bool,
    pub(crate) stop: bool,
}

pub(crate) struct Shared {
    pub(crate) control: Mutex<Control>,
    pub(crate) dirty: AtomicBool,
    pub(crate) waker: Arc<Waker>,
    pub(crate) snapshot: Mutex<Snapshot>,
    pub(crate) counters: Arc<Counters>,
}

impl Shared {
    fn change(&self, f: impl FnOnce(&mut Control)) {
        f(&mut lock(&self.control));
        self.dirty.store(true, std::sync::atomic::Ordering::Release);
        self.waker.wake();
    }
}

/// A poisoned mutex only means another thread panicked holding it; the data is still usable.
pub(crate) fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

#[derive(uniffi::Object)]
pub struct NpEngine {
    shared: Mutex<Option<Arc<Shared>>>,
    policy: Arc<Policy>,
    ipv6_upstream: AtomicBool,
    /// Find a flow's app in `/proc/net` (Android before 10) instead of asking Kotlin.
    proc_net: AtomicBool,
    thread: Mutex<Option<JoinHandle<()>>>,
}

#[uniffi::export]
impl NpEngine {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(NpEngine { shared: Mutex::new(None), policy: Arc::default(), ipv6_upstream: AtomicBool::new(false), proc_net: AtomicBool::new(false), thread: Mutex::new(None) })
    }

    /// Android before 10 (no `getConnectionOwnerUid`): the engine reads `/proc/net` itself to
    /// find a flow's app, and the resolver passed to [`NpEngine::start`] is not asked. Set
    /// before starting.
    pub fn set_proc_net(&self, on: bool) {
        self.proc_net.store(on, std::sync::atomic::Ordering::Relaxed);
    }

    /// Takes the TUN fd (`ParcelFileDescriptor.detachFd()`; closed when the loop ends) and runs
    /// the tunnel on its own thread.
    pub fn start(
        &self,
        tun_fd: i32,
        protector: Arc<dyn SocketProtector>,
        resolver: Arc<dyn UidResolver>,
    ) -> Result<(), NpError> {
        if tun_fd < 0 {
            return Err(NpError::Io { reason: format!("bad fd {tun_fd}") });
        }
        // SAFETY: Kotlin detached the fd and hands its ownership over.
        let tun = unsafe { OwnedFd::from_raw_fd(tun_fd) };
        let counters = Arc::new(Counters::default());
        let resolve: Resolve = if self.proc_net.load(std::sync::atomic::Ordering::Relaxed) {
            Box::new(|f: &Flow| {
                // A socket may not be listed yet when its first packet comes: once more, shortly.
                let uid = crate::procnet::owner_uid(f.proto, f.app, f.remote);
                if uid >= 0 {
                    return uid;
                }
                std::thread::sleep(std::time::Duration::from_millis(10));
                crate::procnet::owner_uid(f.proto, f.app, f.remote)
            })
        } else {
            #[cfg(target_os = "android")]
            let jni = crate::uid_jni::take();
            Box::new(move |f: &Flow| {
                #[cfg(target_os = "android")]
                if let Some(j) = &jni {
                    return j.owner_uid(f);
                }
                resolver.owner_uid(f.proto, ip_bytes(f.app.ip()), f.app.port(), ip_bytes(f.remote.ip()), f.remote.port())
            })
        };
        let waker = Arc::new(Waker::new()?);
        let w = waker.clone();
        let wake: Wake = Box::new(move || w.wake());
        let p = protector.clone();
        let hooks = CountingHooks::with_policy(counters.clone(), Some(resolve), self.policy.clone(), Some(wake))
            .with_prober(Box::new(move |fd| p.protect(fd)));
        let stack = Stack::with_hooks(Box::new(move |fd| protector.protect(fd)), hooks);
        self.start_with(tun, stack, counters, waker)
    }

    /// Which apps may use the network: `blocked` uids are refused (TCP gets an RST, UDP an
    /// ICMP unreachable), and with `strict` flows whose app is unknown too. DNS and the system
    /// (uids 0, 1000, 1051) always pass. `utama` and `latar` are the scheduler's tiers (M5);
    /// every other app is Biasa. With `tcp_for_latar`, Latar apps get no QUIC (UDP 443 is
    /// refused, so they use TCP). Applies at once, to open flows as well; kept across starts.
    pub fn set_policy(&self, blocked: Vec<i32>, strict: bool, utama: Vec<i32>, latar: Vec<i32>, tcp_for_latar: bool) {
        self.policy.set(Rules {
            blocked: blocked.into_iter().collect(),
            strict,
            utama: utama.into_iter().collect(),
            latar: latar.into_iter().collect(),
            tcp_for_latar,
        });
        if let Some(s) = lock(&self.shared).as_ref() {
            s.waker.wake();
        }
    }

    /// Whether the network under the tunnel has IPv6 (without it, AAAA lookups are answered
    /// empty and IPv6 is dropped, so apps go straight to IPv4).
    pub fn set_ipv6_upstream(&self, has: bool) {
        self.ipv6_upstream.store(has, std::sync::atomic::Ordering::Relaxed);
        if let Some(s) = lock(&self.shared).as_ref() {
            s.change(|c| c.ipv6_upstream = Some(has));
        }
    }

    /// Resets every open connection, as when the device changes network: TCP apps get an RST
    /// and reconnect over the new network at once instead of waiting for a timeout.
    pub fn cut_all(&self) {
        if let Some(s) = lock(&self.shared).as_ref() {
            // On a new network the estimator starts over.
            s.counters.network.fetch_add(1, Ordering::AcqRel);
            s.change(|c| c.cut_all = true);
        }
    }

    pub fn snapshot(&self) -> Snapshot {
        lock(&self.shared).as_ref().map(|s| lock(&s.snapshot).clone()).unwrap_or_default()
    }

    /// Traffic per app since the last start, the most first; empty before any start. Kept after
    /// a stop until the next start.
    pub fn apps(&self) -> Vec<AppTraffic> {
        let Some(shared) = lock(&self.shared).clone() else { return Vec::new() };
        let now = shared.counters.now_ms.load(Ordering::Relaxed);
        let mut v: Vec<AppTraffic> = lock(&shared.counters.apps)
            .iter()
            .map(|(&uid, a)| AppTraffic {
                uid,
                bytes_down: a.bytes_down.load(Ordering::Relaxed),
                bytes_up: a.bytes_up.load(Ordering::Relaxed),
                flows_total: a.flows_total.load(Ordering::Relaxed),
                flows_open: a.open.load(Ordering::Relaxed),
                flows_blocked: a.blocked.load(Ordering::Relaxed),
                held: match a.held_at.load(Ordering::Relaxed) {
                    0 => false,
                    at => now + 1 < at + crate::hooks::HELD_FOR_MS,
                },
            })
            .collect();
        v.sort_by_key(|a| (std::cmp::Reverse(a.bytes_down + a.bytes_up), a.uid == UNKNOWN_UID, a.uid));
        v
    }

    /// The seconds with traffic since the last call, oldest first, for the field log (M2.5).
    /// Kept after a stop until the next start.
    pub fn take_seconds(&self) -> Vec<Second> {
        lock(&self.shared).as_ref().map(|s| s.counters.seconds.take()).unwrap_or_default()
    }

    /// Seconds lost because nobody took them in time.
    pub fn seconds_dropped(&self) -> u64 {
        lock(&self.shared).as_ref().map_or(0, |s| s.counters.seconds.dropped.load(Ordering::Relaxed))
    }

    /// False also when the loop ended by itself (the TUN closed): Kotlin then closes the VPN.
    pub fn is_running(&self) -> bool {
        lock(&self.thread).as_ref().is_some_and(|t| !t.is_finished())
    }

    /// Stops the loop and waits for it; the TUN fd is closed. Safe to call twice.
    pub fn stop(&self) {
        if let Some(s) = lock(&self.shared).as_ref() {
            s.change(|c| c.stop = true);
        }
        if let Some(t) = lock(&self.thread).take() {
            let _ = t.join();
        }
    }
}

impl NpEngine {
    /// [`NpEngine::start`] with any network side (tests use a reflector).
    pub fn start_with<N: Network>(&self, tun: OwnedFd, net: N, counters: Arc<Counters>, waker: Arc<Waker>) -> Result<(), NpError> {
        let mut slot = lock(&self.thread);
        if slot.as_ref().is_some_and(|t| !t.is_finished()) {
            return Err(NpError::AlreadyRunning);
        }
        tunnel::set_nonblocking(&tun)?;
        let shared = Arc::new(Shared {
            control: Mutex::new(Control::default()),
            dirty: AtomicBool::new(false),
            waker,
            snapshot: Mutex::new(Snapshot { running: true, ..Snapshot::default() }),
            counters,
        });
        *lock(&self.shared) = Some(shared.clone());
        let v6 = self.ipv6_upstream.load(std::sync::atomic::Ordering::Relaxed);
        let t = std::thread::Builder::new()
            .name("np-tunnel".into())
            .spawn(move || {
                let stage = PassThrough::new(shared.clone(), v6);
                tunnel::run(tun, net, stage, &shared.waker)
            })
            .map_err(|e| NpError::Io { reason: e.to_string() })?;
        *slot = Some(t);
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    //! The engine end to end on the host: a SOCK_SEQPACKET socketpair stands in for the TUN,
    //! a reflector or the real stack for the network.
    use super::*;
    use std::os::fd::AsRawFd;
    use std::time::{Duration, Instant};
    use tunnel_core::net::{ACK, FIN, Out, SYN};

    /// Sends every packet straight back with source and destination swapped; counts cut_all.
    struct Reflect(Vec<Vec<u8>>, Arc<AtomicBool>);

    impl Network for Reflect {
        fn send(&mut self, mut p: Vec<u8>) {
            let (a, b) = p.split_at_mut(16);
            a[12..16].swap_with_slice(&mut b[..4]);
            self.0.push(p);
        }
        fn recv(&mut self, out: &mut Vec<Vec<u8>>) {
            out.append(&mut self.0);
        }
        fn cut_all(&mut self) {
            self.1.store(true, std::sync::atomic::Ordering::SeqCst);
        }
    }

    fn waker() -> Arc<Waker> {
        Arc::new(Waker::new().unwrap())
    }

    fn tun_pair() -> (OwnedFd, OwnedFd) {
        let mut sv = [0; 2];
        // SAFETY: socketpair fills two fresh descriptors on success.
        let r = unsafe { libc::socketpair(libc::AF_UNIX, libc::SOCK_SEQPACKET, 0, sv.as_mut_ptr()) };
        assert_eq!(r, 0);
        unsafe { (OwnedFd::from_raw_fd(sv[0]), OwnedFd::from_raw_fd(sv[1])) }
    }

    fn send(fd: &OwnedFd, p: &[u8]) {
        let n = unsafe { libc::write(fd.as_raw_fd(), p.as_ptr().cast(), p.len()) };
        assert_eq!(n, p.len() as isize);
    }

    fn recv_all(fd: &OwnedFd, wait: Duration) -> Vec<Vec<u8>> {
        let mut out = Vec::new();
        let end = Instant::now() + wait;
        let mut buf = [0u8; 2048];
        while let Some(left) = end.checked_duration_since(Instant::now()) {
            let mut pfd = libc::pollfd { fd: fd.as_raw_fd(), events: libc::POLLIN, revents: 0 };
            if unsafe { libc::poll(&mut pfd, 1, left.as_millis() as i32) } <= 0 {
                break;
            }
            let n = unsafe { libc::read(fd.as_raw_fd(), buf.as_mut_ptr().cast(), buf.len()) };
            if n <= 0 {
                break;
            }
            out.push(buf[..n as usize].to_vec());
        }
        out
    }

    /// An IPv4 packet from 10.111.222.1:5000 to 93.184.216.34:7777 ending in `tag` (a TCP
    /// segment: the reflector does not care what is in it).
    fn packet(tag: u8) -> Vec<u8> {
        let mut o = Out::default();
        let from = "10.111.222.1:5000".parse().unwrap();
        let to = "93.184.216.34:7777".parse().unwrap();
        o.tcp(from, to, 1, 0, ACK, 100, &[], &[tag]);
        o.packets.remove(0)
    }

    #[test]
    fn passes_everything_in_order_and_takes_control() {
        let (app, tun) = tun_pair();
        let cut = Arc::new(AtomicBool::new(false));
        let e = NpEngine::new();
        e.start_with(tun, Reflect(Vec::new(), cut.clone()), Arc::new(Counters::default()), waker()).unwrap();
        for i in 1..=100 {
            send(&app, &packet(i));
        }
        let got = recv_all(&app, Duration::from_millis(300));
        assert_eq!(got.len(), 100);
        assert_eq!(got.iter().map(|p| p[p.len() - 1]).collect::<Vec<_>>(), (1..=100).collect::<Vec<_>>());
        assert_eq!(&got[0][12..16], &[93, 184, 216, 34], "swapped by the reflector");

        e.cut_all();
        std::thread::sleep(Duration::from_millis(50));
        assert!(cut.load(std::sync::atomic::Ordering::SeqCst), "cut_all reaches the network");

        std::thread::sleep(Duration::from_millis(250));
        let s = e.snapshot();
        assert!(s.running);
        assert_eq!((s.packets_out, s.packets_in), (100, 100));
        assert_eq!(s.bytes_out, 100 * packet(1).len() as u64);
        e.stop();
        assert!(!e.is_running());
        assert!(!e.snapshot().running, "the last snapshot says stopped");
    }

    #[test]
    fn closing_the_tun_ends_the_loop() {
        let (app, tun) = tun_pair();
        let e = NpEngine::new();
        e.start_with(tun, Reflect(Vec::new(), Arc::default()), Arc::default(), waker()).unwrap();
        assert_eq!(
            e.start_with(tun_pair().1, Reflect(Vec::new(), Arc::default()), Arc::default(), waker()),
            Err(NpError::AlreadyRunning)
        );
        drop(app);
        let end = Instant::now() + Duration::from_secs(2);
        while e.is_running() && Instant::now() < end {
            std::thread::sleep(Duration::from_millis(10));
        }
        assert!(!e.is_running(), "Kotlin sees it and closes the VPN");
    }

    /// A download from a real server through the real stack: the hooks count the flow and every
    /// byte, and the flow closes once the server is done. `size` bytes, client window 64 KB.
    fn download(size: usize) -> (Snapshot, Duration, f64) {
        download_with(size, &[])
    }

    /// The engine as `start` wires it (policy, resolver waking the loop), with a resolver that
    /// says 10123 for the test's flow, and `blocked` set before the start.
    fn download_with(size: usize, blocked: &[i32]) -> (Snapshot, Duration, f64) {
        use std::io::Write;
        use std::net::{SocketAddr, TcpListener};
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let to = server.local_addr().unwrap();
        let srv = std::thread::spawn(move || {
            let (mut c, _) = server.accept().unwrap();
            let chunk = vec![7u8; 1 << 20];
            let mut left = size;
            while left > 0 {
                let n = left.min(chunk.len());
                c.write_all(&chunk[..n]).unwrap();
                left -= n;
            }
        });
        let (app, tun) = tun_pair();
        let counters = Arc::new(Counters::default());
        let e = NpEngine::new();
        // As getConnectionOwnerUid would: the app's end as the app sees it, the server's address.
        let resolve: Resolve = Box::new(move |f: &Flow| {
            if f.app.to_string() == "10.111.222.1:40100" && f.remote == to { 10123 } else { -1 }
        });
        e.set_policy(blocked.to_vec(), false, vec![], vec![], true);
        let w = waker();
        let w2 = w.clone();
        let wake: Wake = Box::new(move || w2.wake());
        let hooks = CountingHooks::with_policy(counters.clone(), Some(resolve), e.policy.clone(), Some(wake));
        let stack = Stack::with_hooks(Box::new(|_| true), hooks);
        e.start_with(tun, stack, counters, w).unwrap();
        let me: SocketAddr = "10.111.222.1:40100".parse().unwrap();
        let seg = |seq: u32, ack: u32, flags: u8, opts: &[u8]| {
            let mut o = Out::default();
            o.tcp(me, to, seq, ack, flags, 512, opts, &[]); // 512 << 7 = 64 KB
            o.packets.remove(0)
        };
        let (cpu0, t0) = (cpu_ms(), Instant::now());
        send(&app, &seg(1, 0, SYN, &[2, 4, 0x05, 0xB4, 1, 3, 3, 7]));
        let synack = recv_all(&app, Duration::from_millis(500));
        let mut ack = u32::from_be_bytes(synack[0][24..28].try_into().unwrap()).wrapping_add(1);
        send(&app, &seg(2, ack, ACK, &[]));
        let (mut got, mut fin) = (0usize, false);
        let mut buf = [0u8; 2048];
        while !fin && t0.elapsed() < Duration::from_secs(60) {
            let mut pfd = libc::pollfd { fd: app.as_raw_fd(), events: libc::POLLIN, revents: 0 };
            if unsafe { libc::poll(&mut pfd, 1, 100) } <= 0 {
                send(&app, &seg(2, ack, ACK, &[]));
                continue;
            }
            loop {
                let n = unsafe { libc::recv(app.as_raw_fd(), buf.as_mut_ptr().cast(), buf.len(), libc::MSG_DONTWAIT) };
                if n <= 0 {
                    break;
                }
                let p = &buf[..n as usize];
                let seq = u32::from_be_bytes(p[24..28].try_into().unwrap());
                let data = p.len() - 20 - (p[32] >> 4) as usize * 4;
                if seq == ack {
                    got += data;
                    ack = ack.wrapping_add(data as u32);
                    if p[33] & FIN != 0 {
                        ack = ack.wrapping_add(1);
                        fin = true;
                    }
                }
            }
            send(&app, &seg(2, ack, if fin { ACK | FIN } else { ACK }, &[]));
        }
        let (cpu, wall) = (cpu_ms() - cpu0, t0.elapsed());
        assert_eq!(got, size);
        srv.join().unwrap();
        std::thread::sleep(Duration::from_millis(300));
        let s = e.snapshot();
        e.stop();
        let apps = e.apps();
        assert_eq!(apps.len(), 1);
        assert_eq!(
            apps[0],
            AppTraffic { uid: 10123, bytes_down: size as u64, bytes_up: 0, flows_total: 1, flows_open: 0, flows_blocked: 0, held: false },
            "the flow is the app's, and after a stop the numbers stay"
        );
        (s, wall, cpu)
    }

    fn cpu_ms() -> f64 {
        let mut u: libc::rusage = unsafe { std::mem::zeroed() };
        unsafe { libc::getrusage(libc::RUSAGE_SELF, &mut u) };
        let t = |v: libc::timeval| v.tv_sec as f64 * 1e3 + v.tv_usec as f64 / 1e3;
        t(u.ru_utime) + t(u.ru_stime)
    }

    #[test]
    fn with_a_policy_an_allowed_app_still_downloads() {
        // Something is blocked, so every new flow waits for its app: the resolver's answer
        // must wake the loop, or the SYN-ACK never comes.
        let (s, _, _) = download_with(1 << 20, &[10999]);
        assert_eq!(s.bytes_down, 1 << 20);
        assert_eq!(s.flows_blocked, 0);
    }

    #[test]
    fn a_blocked_app_gets_an_rst_at_once() {
        use std::net::{SocketAddr, TcpListener};
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let to = server.local_addr().unwrap();
        let (app, tun) = tun_pair();
        let counters = Arc::new(Counters::default());
        let e = NpEngine::new();
        e.set_policy(vec![10123], false, vec![], vec![], true);
        let w = waker();
        let w2 = w.clone();
        let resolve: Resolve = Box::new(|_| {
            std::thread::sleep(Duration::from_millis(5)); // as slow as a binder call
            10123
        });
        let hooks = CountingHooks::with_policy(counters.clone(), Some(resolve), e.policy.clone(), Some(Box::new(move || w2.wake())));
        e.start_with(tun, Stack::with_hooks(Box::new(|_| true), hooks), counters, w).unwrap();
        let me: SocketAddr = "10.111.222.1:40200".parse().unwrap();
        let mut o = Out::default();
        o.tcp(me, to, 1, 0, SYN, 512, &[], &[]);
        let t = Instant::now();
        send(&app, &o.packets.remove(0));
        let got = recv_all(&app, Duration::from_millis(300));
        assert_eq!(got.len(), 1);
        assert_eq!(got[0][33] & 0x04, 0x04, "RST");
        assert!(t.elapsed() < Duration::from_secs(1));
        server.set_nonblocking(true).unwrap();
        assert!(server.accept().is_err(), "nothing reached the server");
        std::thread::sleep(Duration::from_millis(250));
        assert_eq!(e.snapshot().flows_blocked, 1);
        e.stop();
        let apps = e.apps();
        assert_eq!((apps[0].uid, apps[0].flows_blocked, apps[0].bytes_down + apps[0].bytes_up), (10123, 1, 0));
    }

    #[test]
    fn hooks_count_a_real_download_and_its_close() {
        const SIZE: usize = 3 << 20;
        let (s, _, _) = download(SIZE);
        assert_eq!(s.bytes_down, SIZE as u64);
        assert_eq!(s.flows_total, 1);
        assert_eq!(s.tcp_open, 0, "closed after both FINs");
        assert_eq!((s.uid_known, s.uid_unknown), (1, 0));
        assert!(s.bytes_in > SIZE as u64, "IP packets carry headers too");
    }

    /// Host CPU per MB through the whole engine, to compare with clumsy-core's loop_cpu_per_mb
    /// (same client, same window). `cargo test --release -- --ignored --nocapture cpu_per_mb`
    #[test]
    #[ignore]
    fn cpu_per_mb() {
        const SIZE: usize = 200 << 20;
        let (_, wall, cpu) = download(SIZE);
        let mb = (SIZE >> 20) as f64;
        println!("np cpu_per_mb: {:.1} ms CPU/MB, {:.0} MB/s", cpu / mb, mb / wall.as_secs_f64());
    }
}
