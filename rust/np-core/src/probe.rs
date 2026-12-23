//! The queue as a small ping sees it (M5). While the scheduler holds a download back, the
//! kernel's receiver RTT for that flow stops being about the network (it measures how slowly
//! we read), and the flows it would sample are the held ones. So while bulk traffic moves the
//! hooks ping the server that moved the most bulk in the last second, twice a second (64 bytes each way, not a speed test)
//! from an unprivileged ICMP socket outside the tunnel: the queue is that RTT over the lowest
//! seen for the same server.
//!
//! A server that never answers is given up after [`GIVE_UP`] tries, and another bulk flow's
//! server is tried. A probe that an answering server leaves unanswered for [`LOST_MS`] counts
//! as a queue that long: the link's buffer may have overflowed.

use std::collections::{HashMap, HashSet, VecDeque};
use std::net::{IpAddr, SocketAddr};
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd};

/// Makes a socket go around the tunnel (`VpnService.protect`).
pub type Protect = Box<dyn FnMut(RawFd) -> bool + Send>;

pub const EVERY_MS: u64 = 500;
/// Unanswered this long: lost.
pub const LOST_MS: u64 = 3000;
/// Unanswered tries before a server that never answered is given up.
const GIVE_UP: u32 = 4;
/// Samples older than this say nothing about the queue now.
const FRESH_MS: u64 = 2000;

pub struct Prober {
    protect: Option<Protect>,
    v4: Option<OwnedFd>,
    v6: Option<OwnedFd>,
    target: Option<IpAddr>,
    seq: u16,
    /// (seq, sent at, sent at in µs of the wall clock) of probes in flight to `target`.
    sent: VecDeque<(u16, u64, u64)>,
    /// Lowest RTT seen per server, ms.
    base: HashMap<IpAddr, u32>,
    answered: HashSet<IpAddr>,
    silent: HashSet<IpAddr>,
    tries: u32,
    next_at: u64,
    /// (at, queue ms) since the last second.
    samples: Vec<(u64, u32)>,
    last: Option<(u64, u32)>,
    /// RTTs since the last second (ms; a lost probe as [`LOST_MS`] over its server's lowest):
    /// the ping any packet behind the bulk waits, which the screen shows (M6).
    pings: Vec<u32>,
    /// The last answer's RTT and the lowest for its server, ms (for STATUS).
    pub last_rtt: (u32, u32),
}

impl Prober {
    /// Without `protect` it never probes (tests on the host, where no tunnel is in the way,
    /// may pass one that allows everything).
    pub fn new(protect: Option<Protect>) -> Self {
        Prober {
            protect,
            v4: None,
            v6: None,
            target: None,
            seq: 0,
            sent: VecDeque::new(),
            base: HashMap::new(),
            answered: HashSet::new(),
            silent: HashSet::new(),
            tries: 0,
            next_at: 0,
            samples: Vec::new(),
            last: None,
            pings: Vec::new(),
            last_rtt: (0, 0),
        }
    }

    /// The network changed: servers' RTTs are not what they were.
    pub fn reset(&mut self) {
        let protect = self.protect.take();
        *self = Prober::new(protect);
    }

    /// The RTT of a handshake with `server` (ms): taken before a download filled the queue, so
    /// a truer lowest than pings that start once it is full.
    pub fn seed(&mut self, server: IpAddr, rtt_ms: u32) {
        if rtt_ms > 0 {
            let b = self.base.entry(server).or_insert(rtt_ms);
            *b = (*b).min(rtt_ms);
        }
    }

    /// Whether `server` may be probed (not given up on).
    pub fn usable(&self, server: &IpAddr) -> bool {
        !self.silent.contains(server)
    }

    /// Called often (each turn of the loop): reads answers, and with `server` (the server of a
    /// bulk flow, while there is one) sends the next probe when it is due.
    pub fn turn(&mut self, server: Option<IpAddr>, now: u64) {
        self.read(now);
        self.expire(now);
        let Some(server) = server else { return };
        // The server that moves the most bulk now: its path surely goes through the queue
        // that bulk fills (another app's server may be on a path that does not). Each
        // server's lowest RTT is kept, so switching loses nothing but probes in flight.
        if self.target != Some(server) && self.usable(&server) {
            self.target = Some(server);
            self.sent.clear();
            self.tries = 0;
        }
        if now >= self.next_at {
            self.next_at = now + EVERY_MS;
            self.send(now);
        }
    }

    /// The standing queue over the last second (ms; the lowest fresh sample: on a slow link
    /// a ping that lands behind a packet or two waits for them, which is no standing queue),
    /// if probes say.
    pub fn queue_ms(&mut self, now: u64) -> Option<u32> {
        let s = std::mem::take(&mut self.samples);
        if let Some(&min) = s.iter().min_by_key(|x| x.1) {
            self.last = Some(min);
        }
        self.last.filter(|(at, _)| now < at + FRESH_MS).map(|x| x.1)
    }

    /// The most any queue on the way can be now (ms): a ping waits in it whole, so the longest
    /// RTT of the last second's answers, or the age of a probe still out. None without an
    /// answer in that second. Call before [`Prober::ping_ms`], which takes the answers.
    pub fn queue_at_most_ms(&self, now: u64) -> Option<u32> {
        let out = self.sent.front().map_or(0, |s| now.saturating_sub(s.1) as u32);
        self.pings.iter().max().map(|&p| p.max(out))
    }

    /// The median RTT of the last second's probes (ms), if any went out: "ping while busy".
    pub fn ping_ms(&mut self) -> Option<u32> {
        let mut p = std::mem::take(&mut self.pings);
        if p.is_empty() {
            return None;
        }
        p.sort_unstable();
        Some(p[p.len() / 2])
    }

    fn socket(&mut self, v6: bool) -> Option<RawFd> {
        let slot = if v6 { &mut self.v6 } else { &mut self.v4 };
        if slot.is_none() {
            let protect = self.protect.as_mut()?;
            let (family, proto) = if v6 { (libc::AF_INET6, libc::IPPROTO_ICMPV6) } else { (libc::AF_INET, libc::IPPROTO_ICMP) };
            // SAFETY: plain syscall; the result is checked before it is owned.
            let fd = unsafe { libc::socket(family, libc::SOCK_DGRAM | libc::SOCK_NONBLOCK | libc::SOCK_CLOEXEC, proto) };
            if fd < 0 {
                return None;
            }
            // SAFETY: a fresh descriptor nobody else owns.
            let fd = unsafe { OwnedFd::from_raw_fd(fd) };
            if !protect(fd.as_raw_fd()) {
                return None;
            }
            *slot = Some(fd);
        }
        slot.as_ref().map(|f| f.as_raw_fd())
    }

    fn send(&mut self, now: u64) {
        let Some(to) = self.target else { return };
        let Some(fd) = self.socket(to.is_ipv6()) else { return };
        self.seq = self.seq.wrapping_add(1);
        let kind = if to.is_ipv6() { 128 } else { 8 };
        // Echo request; the kernel fills in the id and the checksum of a ping socket.
        let mut p = [0u8; 16];
        p[0] = kind;
        p[6..8].copy_from_slice(&self.seq.to_be_bytes());
        p[8..16].copy_from_slice(&now.to_be_bytes());
        let (ss, len) = sockaddr(SocketAddr::new(to, 0));
        // SAFETY: p and ss are valid for their lengths.
        let r = unsafe { libc::sendto(fd, p.as_ptr().cast(), p.len(), 0, (&ss as *const libc::sockaddr_storage).cast(), len) };
        if r > 0 {
            self.sent.push_back((self.seq, now, wall_us()));
            if self.sent.len() > 16 {
                self.sent.pop_front();
            }
        }
    }

    /// Takes the probe an answer is for (sent at, by both clocks). Older ones still out are lost,
    /// not queued: the queue is first in, first out, so they would have been answered before.
    /// Counted as [`LOST_MS`] of queue, one lost ping on idle Wi-Fi looked like a full link.
    fn answer(&mut self, seq: u16) -> Option<(u64, u64)> {
        let i = self.sent.iter().position(|s| s.0 == seq)?;
        self.sent.drain(..=i).next_back().map(|(_, at, us)| (at, us))
    }

    fn read(&mut self, now: u64) {
        for v6 in [false, true] {
            let Some(fd) = (if v6 { &self.v6 } else { &self.v4 }).as_ref().map(|f| f.as_raw_fd()) else { continue };
            let mut b = [0u8; 64];
            let mut from: libc::sockaddr_storage = unsafe { std::mem::zeroed() };
            loop {
                let mut flen = std::mem::size_of::<libc::sockaddr_storage>() as libc::socklen_t;
                // SAFETY: b and from are valid for their lengths.
                let n = unsafe {
                    libc::recvfrom(fd, b.as_mut_ptr().cast(), b.len(), libc::MSG_DONTWAIT, (&mut from as *mut libc::sockaddr_storage).cast(), &mut flen)
                };
                if n < 8 {
                    break;
                }
                let reply = if v6 { 129 } else { 0 };
                if b[0] != reply {
                    continue;
                }
                let seq = u16::from_be_bytes([b[6], b[7]]);
                let Some((at, sent_us)) = self.answer(seq) else { continue };
                let Some(t) = self.target else { continue };
                // When the kernel got the answer, not when the loop came round to read it (a
                // held-back loop may sleep 200 ms).
                let rtt = match arrived_us(fd) {
                    Some(us) if us >= sent_us => ((us - sent_us) / 1000) as u32,
                    _ => now.saturating_sub(at) as u32,
                };
                self.answered.insert(t);
                self.tries = 0;
                let base = self.base.entry(t).or_insert(rtt);
                *base = (*base).min(rtt);
                self.last_rtt = (rtt, *base);
                self.samples.push((now, rtt - *base));
                self.pings.push(rtt);
            }
        }
    }

    /// Probes unanswered for [`LOST_MS`]: a server that never answered is given up after a
    /// few; for one that did, a lost probe is a queue at least that long.
    fn expire(&mut self, now: u64) {
        while let Some(&(_, at, _)) = self.sent.front() {
            if now < at + LOST_MS {
                break;
            }
            self.sent.pop_front();
            let Some(t) = self.target else { continue };
            if self.answered.contains(&t) {
                self.samples.push((now, LOST_MS as u32));
                self.pings.push(self.base.get(&t).copied().unwrap_or(0) + LOST_MS as u32);
            } else {
                self.tries += 1;
                if self.tries >= GIVE_UP {
                    self.silent.insert(t);
                    self.target = None;
                    self.sent.clear();
                    return;
                }
            }
        }
    }
}

/// The wall clock in µs (the clock of [`arrived_us`]).
fn wall_us() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_micros() as u64)
}

/// When the last datagram read from `fd` arrived (`SIOCGSTAMP`), µs of the wall clock.
fn arrived_us(fd: RawFd) -> Option<u64> {
    const SIOCGSTAMP: libc::c_ulong = 0x8906;
    // SAFETY: an all-zero timeval is valid.
    let mut tv: libc::timeval = unsafe { std::mem::zeroed() };
    // SAFETY: SIOCGSTAMP writes one timeval.
    let r = unsafe { libc::ioctl(fd, SIOCGSTAMP as _, &mut tv) };
    (r == 0).then(|| tv.tv_sec as u64 * 1_000_000 + tv.tv_usec as u64)
}

fn sockaddr(to: SocketAddr) -> (libc::sockaddr_storage, libc::socklen_t) {
    // SAFETY: an all-zero sockaddr_storage is valid.
    let mut ss: libc::sockaddr_storage = unsafe { std::mem::zeroed() };
    let len = match to {
        SocketAddr::V4(a) => {
            let sin = libc::sockaddr_in {
                sin_family: libc::AF_INET as libc::sa_family_t,
                sin_port: 0,
                sin_addr: libc::in_addr { s_addr: u32::from_ne_bytes(a.ip().octets()) },
                sin_zero: [0; 8],
            };
            // SAFETY: sockaddr_storage is larger than sockaddr_in.
            unsafe { std::ptr::write((&mut ss as *mut libc::sockaddr_storage).cast(), sin) };
            std::mem::size_of::<libc::sockaddr_in>()
        }
        SocketAddr::V6(a) => {
            let sin6 = libc::sockaddr_in6 {
                sin6_family: libc::AF_INET6 as libc::sa_family_t,
                sin6_port: 0,
                sin6_flowinfo: 0,
                sin6_addr: libc::in6_addr { s6_addr: a.ip().octets() },
                sin6_scope_id: 0,
            };
            // SAFETY: sockaddr_storage is larger than sockaddr_in6.
            unsafe { std::ptr::write((&mut ss as *mut libc::sockaddr_storage).cast(), sin6) };
            std::mem::size_of::<libc::sockaddr_in6>()
        }
    };
    (ss, len as libc::socklen_t)
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_probe_overtaken_by_a_later_answer_is_no_queue() {
        let mut p = super::Prober::new(None);
        let server = "192.0.2.1".parse().unwrap();
        p.target = Some(server);
        p.answered.insert(server);
        p.sent.extend([(1, 0, 0), (2, 500, 500_000), (3, 1000, 1_000_000)]);
        assert_eq!(p.answer(2), Some((500, 500_000)));
        assert_eq!(p.answer(1), None);
        p.expire(super::LOST_MS + 100);
        assert_eq!(p.queue_ms(super::LOST_MS + 100), None, "probe 1 was lost");
        p.expire(1000 + super::LOST_MS);
        assert_eq!(p.queue_ms(1000 + super::LOST_MS), Some(super::LOST_MS as u32), "nothing came after probe 3");
    }

    use super::*;
    use std::time::{Duration, Instant};

    #[test]
    fn loopback_answers_and_its_queue_is_near_zero() {
        // Unprivileged ICMP needs net.ipv4.ping_group_range to include us.
        let probe = unsafe { libc::socket(libc::AF_INET, libc::SOCK_DGRAM, libc::IPPROTO_ICMP) };
        if probe < 0 {
            eprintln!("skipped: no unprivileged ICMP sockets here");
            return;
        }
        unsafe { libc::close(probe) };
        let mut p = Prober::new(Some(Box::new(|_| true)));
        let t0 = Instant::now();
        let lo: IpAddr = "127.0.0.1".parse().unwrap();
        let mut got = None;
        while t0.elapsed() < Duration::from_secs(3) && got.is_none() {
            let now = t0.elapsed().as_millis() as u64;
            p.turn(Some(lo), now);
            std::thread::sleep(Duration::from_millis(20));
            if now > 1200 {
                got = p.queue_ms(now);
            }
        }
        // Timed by the kernel's arrival stamp, not by the 20 ms turns: no queue.
        assert!(got.is_some_and(|q| q < 3), "{got:?}");
        assert!(p.usable(&lo));
    }

    #[test]
    fn a_server_that_never_answers_is_given_up() {
        let mut p = Prober::new(Some(Box::new(|_| true)));
        // TEST-NET-1: nobody answers (or the host has no route and sendto fails: then no
        // probe is in flight, and nothing is given up either).
        let ghost: IpAddr = "192.0.2.1".parse().unwrap();
        p.target = Some(ghost);
        for i in 0..GIVE_UP as u64 {
            p.sent.push_back((i as u16, i * EVERY_MS, 0));
        }
        p.expire(100_000);
        assert!(!p.usable(&ghost));
        assert_eq!(p.queue_ms(100_000), None, "no sample from a silent server");
    }

    #[test]
    fn a_probe_lost_on_an_answering_server_is_a_long_queue() {
        let mut p = Prober::new(None);
        let s: IpAddr = "192.0.2.2".parse().unwrap();
        p.target = Some(s);
        p.answered.insert(s);
        p.base.insert(s, 40);
        p.sent.push_back((1, 0, 0));
        p.expire(LOST_MS);
        assert_eq!(p.queue_ms(LOST_MS), Some(LOST_MS as u32));
        assert_eq!(p.ping_ms(), Some(40 + LOST_MS as u32), "the ping it would have had: at least");
        assert_eq!(p.ping_ms(), None, "taken");
        assert_eq!(p.queue_ms(LOST_MS + FRESH_MS), None, "stale");
    }

    #[test]
    fn the_ping_is_the_seconds_median() {
        let mut p = Prober::new(None);
        p.pings = vec![900, 120, 130, 4000, 125];
        assert_eq!(p.ping_ms(), Some(130));
    }
}
