//! Roketnas's say in each flow ([`FlowHooks`]). For now every flow is allowed and read as fast as
//! the app takes it. The hooks find out which app owns each new flow (M2) and count what goes
//! through, in total and per app.
//!
//! Finding the app is slow: `getConnectionOwnerUid` is a binder call reached through JNA, 2–3 ms
//! on the test phone and up to 20 ms, far too long for the loop to wait on every new flow. So a
//! thread of its own asks, and the flow goes on meanwhile: its bytes are kept aside and handed
//! to its app once the answer comes back. Only when the policy could block something (M3,
//! [`crate::policy`]) does a new flow wait: tunnel-core holds its SYN or datagrams until the
//! answer, and the resolver wakes the loop to hand over the verdict.
//!
//! The hooks also log each second's traffic and upstream RTT for the field test (M2.5, see
//! [`crate::field`]).
//!
//! The counters are atomics shared with [`crate::engine::NpEngine`], so Kotlin can read them
//! without waiting for the loop. They are touched once per socket read or write, not per packet.
//! The table of apps is behind a mutex, taken only when a flow's app becomes known (and by
//! Kotlin's reads).

use crate::policy::{Policy, Rules, exempt, is_quic};
use crate::probe::{LOST_MS, Protect, Prober};
use crate::scheduler::{Lane, Scheduler, Tier};
use std::net::IpAddr;
use crate::estimator::Estimate;
use crate::field::{ASKING_UID, Recorder, SAMPLE_EVERY_MS, SecondLog, TcpSample, send_queue, tcp_info};
use std::collections::HashMap;
use std::os::fd::RawFd;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::mpsc::{Receiver, Sender, TryRecvError, channel};
use std::sync::{Arc, Mutex};
use std::time::Instant;
use tunnel_core::Direction;
use tunnel_core::net::{Flow, FlowHooks, Verdict};
use tunnel_core::packet::PROTO_TCP;

/// The uid of an app we could not identify (as `getConnectionOwnerUid` says, `INVALID_UID`).
pub const UNKNOWN_UID: i32 = -1;

/// Which app owns a flow: its uid, or [`UNKNOWN_UID`]. Called on the resolver's thread once per
/// new flow, just after it opened (the app's own socket exists by then).
pub type Resolve = Box<dyn FnMut(&Flow) -> i32 + Send>;

/// Wakes the loop (tunnel-core's `Waker`) from the resolver's thread.
pub type Wake = Box<dyn Fn() + Send>;

/// One app's traffic since the tunnel started.
#[derive(Debug, Default)]
pub struct AppCounters {
    pub bytes_down: AtomicU64,
    pub bytes_up: AtomicU64,
    pub flows_total: AtomicU64,
    pub open: AtomicU64,
    /// Flows blocked by the policy: refused at the start, or reset when it changed.
    pub blocked: AtomicU64,
    /// When one of its Biasa or Latar flows last asked to move while the scheduler limited that
    /// way (loop clock ms + 1; 0: never): it is held back (M6, shown on screen).
    pub held_at: AtomicU64,
}

/// How recent [`AppCounters::held_at`] must be for the app to count as held back now.
pub const HELD_FOR_MS: u64 = 2000;

/// What the hooks have seen since the tunnel started.
#[derive(Debug, Default)]
pub struct Counters {
    pub tcp_open: AtomicU64,
    pub udp_open: AtomicU64,
    pub flows_total: AtomicU64,
    pub flows_blocked: AtomicU64,
    /// Bytes read from servers (download) and written to them (upload), payload only.
    pub bytes_down: AtomicU64,
    pub bytes_up: AtomicU64,
    /// Flows whose app was found, and not (of those, UDP).
    pub uid_known: AtomicU64,
    pub uid_unknown: AtomicU64,
    pub uid_unknown_udp: AtomicU64,
    /// Time the resolver spent asking, in µs: all of it and the slowest call.
    pub uid_us_total: AtomicU64,
    pub uid_us_max: AtomicU64,
    /// Per uid ([`UNKNOWN_UID`] for the flows nobody owns), once their app is known.
    pub apps: Mutex<HashMap<i32, Arc<AppCounters>>>,
    /// Seconds with traffic, for the field log.
    pub seconds: SecondLog,
    /// The estimator's latest (M4), updated once a second.
    pub estimate: Mutex<Estimate>,
    /// Bumped when the network under the tunnel changes: the estimator starts over.
    pub network: AtomicU64,
    /// The scheduler's target rates (bytes/s, 0: not limiting), updated once a second, and
    /// bytes of datagrams from servers it dropped.
    pub target_down: AtomicU64,
    pub target_up: AtomicU64,
    pub udp_dropped: AtomicU64,
    /// Bytes of datagrams from apps it dropped, and QUIC flows of Latar apps refused so that
    /// they use TCP (not counted as blocked).
    pub udp_dropped_up: AtomicU64,
    pub quic_to_tcp: AtomicU64,
    /// The queue as the last second's pings saw it, ms (`u64::MAX`: no ping answered lately).
    pub probe_queue_ms: AtomicU64,
    /// The last ping's RTT and its server's lowest, ms.
    pub probe_rtt_ms: AtomicU64,
    pub probe_base_ms: AtomicU64,
    /// The median ping of the last second's probes, ms (0 or `u64::MAX`: none went out).
    pub busy_ping_ms: AtomicU64,
    /// The loop's clock (ms), each turn: what [`AppCounters::held_at`] is against.
    pub now_ms: AtomicU64,
}

impl Counters {
    fn open(&self, flow: &Flow) -> &AtomicU64 {
        if flow.proto == PROTO_TCP { &self.tcp_open } else { &self.udp_open }
    }

    fn app(&self, uid: i32) -> Arc<AppCounters> {
        crate::engine::lock(&self.apps).entry(uid).or_default().clone()
    }
}

/// Whose a flow is: known, or still being asked (with the bytes so far).
enum Owner {
    Known(i32, Arc<AppCounters>),
    Asking { down: u64, up: u64 },
}

struct Entry {
    /// Tells this flow from an earlier one between the same two ends.
    id: u64,
    owner: Owner,
    /// The upstream socket of a connected TCP flow (open until on_close returns).
    fd: Option<RawFd>,
    /// Written to the server since its last RTT sample, and when the next one may be taken.
    sent: bool,
    next_sample: u64,
    /// When the next receiver-RTT sample may be taken.
    next_rcv: u64,
    /// Bytes the server had acknowledged at the last sweep, and whether this flow has upload
    /// the server may still acknowledge.
    acked: u64,
    /// Bytes written to its socket so far, and the lowest RTT seen (µs: the kernel's, or on a
    /// kernel without `tcpi_min_rtt` the lowest smoothed RTT read).
    written: u64,
    /// When its socket connected (ms): the pace of its first window counts from then.
    connected_at: u64,
    min_rtt_us: u32,
    uploading: bool,
    /// Its app's tier (Biasa until the app is known).
    tier: Tier,
    /// The `SO_RCVBUF` set on its socket to hold a download back (0: the kernel's own), and
    /// the RTT of its handshake (ms) that sizes it.
    rcvbuf: usize,
    rtt_ms: u32,
    /// The `SO_SNDBUF` set on its socket.
    sndbuf: usize,
    /// Started before the scheduler had a target, with a small receive buffer that doubles
    /// each second the queue stays low (see [`RAMP_RCVBUF`]).
    ramp: bool,
    /// Its receive buffer was set before `connect()` (a Latar flow on a link not known to be
    /// fast): the window clamp stays where the buffer was then, so it is raised with it.
    clamped: bool,
    /// The kernel's pacing cap on its uploads (`SO_MAX_PACING_RATE`, bytes/s; 0: none).
    pace: u64,
    /// Bytes each way in the current second (to count the bulk flows sharing the link).
    down_sec: u64,
    up_sec: u64,
    /// Waiting for its app before tunnel-core lets it open.
    held: bool,
    /// Already told to tunnel-core as rejected.
    rejected: bool,
}

impl Entry {
    /// Its socket's `TCP_INFO`, with what an old kernel lacks made up: the lowest RTT from the
    /// smoothed RTTs read (the first, right after the handshake, is the handshake's), and the
    /// bytes acknowledged from those written less those still in the send queue.
    fn tcp_info(&mut self) -> Option<TcpSample> {
        let fd = self.fd?;
        let mut t = tcp_info(fd)?;
        let min = if t.min_rtt_us > 0 { t.min_rtt_us } else { t.rtt_us };
        if min > 0 && (self.min_rtt_us == 0 || min < self.min_rtt_us) {
            self.min_rtt_us = min;
        }
        t.min_rtt_us = self.min_rtt_us;
        if t.bytes_acked.is_none() {
            t.bytes_acked = send_queue(fd).map(|q| self.written.saturating_sub(q));
        }
        Some(t)
    }

    /// A flow asked to move and its budget was 0: its app is held back. Only a flow that was
    /// refused counts, not every Biasa or Latar flow while its way is limited (one that never
    /// uses its share is not held back).
    fn note_held(&self, budget: usize, now: u64) {
        if let (0, Owner::Known(_, app)) = (budget, &self.owner) {
            app.held_at.store(now + 1, Ordering::Relaxed);
        }
    }

    fn uid(&self) -> i32 {
        match self.owner {
            Owner::Known(uid, _) => uid,
            Owner::Asking { .. } => ASKING_UID,
        }
    }
}

/// A question for the resolver thread and its answer.
/// (id, flow, held: the loop waits for the answer).
type Ask = (u64, Flow, bool);
type Answer = (u64, Flow, i32);

pub struct CountingHooks {
    counters: Arc<Counters>,
    ask: Option<Sender<Ask>>,
    answers: Option<Receiver<Answer>>,
    next_id: u64,
    /// Questions not answered yet.
    asking: usize,
    flows: HashMap<Flow, Entry>,
    /// Flows that closed before their app was known: their bytes, by id.
    closed_asking: HashMap<u64, (u64, u64)>,
    rec: Recorder,
    policy: Arc<Policy>,
    /// The rules as of [`Policy::generation`] `seen`.
    rules: Rules,
    seen: u64,
    verdicts: Vec<(Flow, Verdict)>,
    /// [`Counters::network`] as last seen.
    network: u64,
    sched: Scheduler,
    prober: Prober,
    /// The server that moved the most bulk (Biasa or Latar) bytes in the last second, and
    /// when: what the prober pings. And this second's bytes per server.
    bulk_server: Option<(IpAddr, u64)>,
    bulk_by_server: HashMap<IpAddr, u64>,
    /// The estimator's upload rate (EWMA, bytes/s): sizes send buffers.
    ewma_up: u64,
    /// Biasa and Latar flows that moved bytes each way in the last second: they share the
    /// target, and so the window it allows.
    bulk_down: usize,
    bulk_up: usize,
    /// The pace shared by Latar uploads before a target (bytes/s; 0: not started, see
    /// [`RAMP_PACE`]).
    up_ramp: u64,
    /// The link held the upload ramp once on this network: it grows in small steps since.
    up_ramp_held: bool,
    /// What the far ends acknowledged of Latar uploads in the second before (bytes), see
    /// sweep_acked: the upload ramp paces those alone, so only they tell whether it held them.
    latar_acked: u64,
    /// The highest queue a moving Biasa or Latar upload saw in the second before (ms), see
    /// sweep_acked.
    up_queue_ms: u32,
    /// The download capacity the estimator is sure of (bytes/s; 0: not sure).
    cap_down: u64,
    /// What the uplink carried last second (bytes/s, acknowledged), from the estimator.
    rate_up: u64,
    /// The uplink's queue was low last second (as the upload lane saw it).
    up_calm: bool,
    /// A paced flow's first window waits for its pace (see [`FIRST_WINDOW`]): when to look again.
    first_window_wake: Option<u64>,
    /// The lowest RTT on this network (ms), from the estimator: a new flow's RTT until its
    /// handshake tells.
    base_rtt_ms: u32,
}

impl CountingHooks {
    /// Without `resolve`, every flow counts as [`UNKNOWN_UID`]'s at once. With it, a thread
    /// named `np-uid` asks; it ends when the hooks are dropped.
    pub fn new(counters: Arc<Counters>, resolve: Option<Resolve>) -> Self {
        Self::with_policy(counters, resolve, Arc::default(), None)
    }

    /// With the policy Kotlin sets, and `wake` for the resolver to hand back held flows.
    pub fn with_policy(counters: Arc<Counters>, resolve: Option<Resolve>, policy: Arc<Policy>, wake: Option<Wake>) -> Self {
        let (ask, answers) = match resolve {
            Some(r) => {
                let (ask, answers) = spawn_resolver(counters.clone(), r, wake);
                (Some(ask), Some(answers))
            }
            None => (None, None),
        };
        CountingHooks {
            counters,
            ask,
            answers,
            next_id: 0,
            asking: 0,
            flows: HashMap::new(),
            closed_asking: HashMap::new(),
            rec: Recorder::default(),
            policy,
            rules: Rules::default(),
            seen: 0,
            verdicts: Vec::new(),
            network: 0,
            sched: Scheduler::default(),
            prober: Prober::new(None),
            bulk_server: None,
            bulk_by_server: HashMap::new(),
            ewma_up: 0,
            bulk_down: 1,
            bulk_up: 1,
            up_ramp: 0,
            up_ramp_held: false,
            latar_acked: 0,
            base_rtt_ms: 0,
            cap_down: 0,
            rate_up: 0,
            up_calm: true,
            first_window_wake: None,
            up_queue_ms: 0,
        }
    }

    /// Pings go out through `protect`ed sockets to measure the queue (without, none).
    pub fn with_prober(mut self, protect: Protect) -> Self {
        self.prober = Prober::new(Some(protect));
        self
    }

    /// Once a second, before the recorder moves on: what servers acknowledged since, for every
    /// flow that uploads. Read here and not per write, since a full send buffer stops writes
    /// while acknowledgements go on; read per write, quiet seconds came out empty and the next
    /// one carried several.
    fn sweep_acked(&mut self, now: u64) {
        if self.rec.second().is_none_or(|s| s == now / 1000) {
            return;
        }
        for e in self.flows.values_mut().filter(|e| e.uploading) {
            let Some(t) = e.tcp_info() else { continue };
            let total = t.bytes_acked.unwrap_or_default();
            let acked = total.saturating_sub(e.acked);
            e.acked = total;
            self.rec.acked(acked);
            if e.tier != Tier::Utama {
                self.sched.up.carried(acked);
            }
            if e.tier == Tier::Latar {
                self.latar_acked += acked;
            }
            if acked > 0 && e.tier != Tier::Utama && t.min_rtt_us > 0 {
                // An upload that moved: its own smoothed RTT over its handshake's is the uplink's
                // queue now. The estimator's median over all flows lags far behind it (stale
                // samples of idle flows), and so does the probe until its base settles.
                let q = t.rtt_us.saturating_sub(t.min_rtt_us) / 1000;
                self.up_queue_ms = self.up_queue_ms.max(q);
            }
            // Nothing new and nothing left to acknowledge: until it writes again.
            e.uploading = acked > 0 || t.unacked > 0;
        }
    }

    /// Hands a new estimate to [`Counters::estimate`] when a second was finished.
    /// The scheduler hears of the second too.
    fn publish(&mut self, now: u64) {
        if self.rec.take_rolled() {
            let e = self.rec.estimate();
            // Flows' RTTs also grow for reasons that are not the link's queue (a server that
            // sends in bits, a phone radio asleep), and one such second had fast Wi-Fi limited.
            // No queue is longer than a ping that went through it: without that, no first cut.
            // Only there: the pace and the buffers do better on the higher of the two.
            let most = self.prober.queue_at_most_ms(now).unwrap_or(u32::MAX);
            *crate::engine::lock(&self.counters.estimate) = e;
            self.ewma_up = e.ewma_up;
            self.base_rtt_ms = e.base_rtt_ms;
            self.cap_down = if e.conf_down > 0 { e.cap_down } else { 0 };
            self.rate_up = e.rate_up;
            let probed = self.prober.queue_ms(now);
            // Downloads that started before a target grow their window while the queue stays
            // low; with a target, the target sizes them.
            let calm = self.sched.down.calm(e.queue_ms.max(probed.unwrap_or(0)), e.rate_down);
            let limited = self.sched.down.target().is_some();
            // Its RTT has the downlink's queue in it too: only while little comes down.
            let up_queue = std::mem::take(&mut self.up_queue_ms) * u32::from(e.rate_down * 4 < e.rate_up);
            let calm_up = self.sched.up.calm(e.queue_ms.max(probed.unwrap_or(0)).max(up_queue), e.rate_up);
            let (mut down, mut up) = (0, 0);
            for f in self.flows.values_mut() {
                if f.tier != Tier::Utama {
                    down += usize::from(f.down_sec > 0);
                    up += usize::from(f.up_sec > 0);
                }
                if f.ramp {
                    ramp(f, limited, calm);
                }
                (f.down_sec, f.up_sec) = (0, 0);
            }
            (self.bulk_down, self.bulk_up) = (down.max(1), up.max(1));
            // The upload ramp grows while uploads leave the queue low and the pace is what held
            // them (see RAMP_PACE).
            // Measured on the Latar uploads it paces: Utama (and Biasa) uploads are not paced,
            // so counted in they grew the ramp past a slow link.
            let latar = std::mem::take(&mut self.latar_acked);
            let ramping = self.up_ramp != 0 && self.up_ramp != RAMP_DONE;
            if ramping && self.sched.up.target().is_none() {
                // Far under it is an upload starting or pausing, not a link.
                let share = latar as f64 / self.up_ramp as f64;
                let held = (0.5..RAMP_FOLLOWED).contains(&share) && up_queue >= RAMP_QUEUE_MS;
                if calm_up && share >= RAMP_FOLLOWED {
                    let grown = if self.up_ramp_held { self.up_ramp * 6 / 5 } else { self.up_ramp * 3 / 2 };
                    self.up_ramp = if self.up_ramp >= MAX_PACE { RAMP_DONE } else { grown.min(MAX_PACE) };
                } else if latar > 0 && (held || !calm_up) {
                    self.up_ramp_held = true;
                    // The link, not the pace, held the uploads (or a queue grew): back to what
                    // got through, under it while a queue drains, so the next step starts from
                    // the link and not over it (EDGE: 8, 12, 18 KB/s on a 12.5 KB/s link).
                    let under = if calm_up { RAMP_UNDER } else { PACE_DRAIN };
                    self.up_ramp = ((latar as f64 * under) as u64).clamp(MIN_PACE, self.up_ramp);
                }
            }
            if let Some((&ip, _)) = self.bulk_by_server.iter().max_by_key(|x| x.1) {
                self.bulk_server = Some((ip, now));
            }
            self.bulk_by_server.clear();
            self.counters.probe_queue_ms.store(probed.map_or(u64::MAX, u64::from), Ordering::Relaxed);
            self.counters.probe_rtt_ms.store(self.prober.last_rtt.0.into(), Ordering::Relaxed);
            self.counters.probe_base_ms.store(self.prober.last_rtt.1.into(), Ordering::Relaxed);
            let ping = self.prober.ping_ms();
            self.counters.busy_ping_ms.store(ping.map_or(u64::MAX, u64::from), Ordering::Relaxed);
            // Until a first cut the estimator's queue (nothing is held back, so the kernel's
            // RTTs are about the link; the pings' lowest RTT may have a queue in it). After
            // it, the pings' (the queue drained, so their lowest RTT is the link's).
            let queue = |lane: &Lane| match lane.target() {
                // Pings only lost (none answered) may be a server that stopped answering: then
                // the flows must see the queue.
                None => Some(e.queue_ms.min(most).max(probed.filter(|&q| u64::from(q) < LOST_MS).unwrap_or(0))),
                Some(_) => probed,
            };
            // The upload's own queue counts even when the pings have none to tell (a probe lost
            // or not yet sent): dropping it left a 2 s uplink queue uncut for seconds.
            let up = match (queue(&self.sched.up), up_queue) {
                (Some(q), u) => Some(q.max(u)),
                (None, 0) => None,
                (None, u) => Some(u),
            };
            let down = queue(&self.sched.down);
            self.up_calm = up.is_none_or(|q| self.sched.up.calm(q, e.rate_up));
            let had = [self.sched.down.target(), self.sched.up.target()];
            self.sched.down.second(e.rate_down, down, now);
            self.sched.up.second(e.rate_up, up, now);
            // Rare (a first cut, a release): why an app was slow can be read afterwards.
            for (name, was, lane, rate, q) in [("down", had[0], &self.sched.down, e.rate_down, down), ("up", had[1], &self.sched.up, e.rate_up, up)] {
                let kbit = |b: f64| (b * 8.0 / 1000.0) as u64;
                match (was, lane.target()) {
                    (None, Some(t)) => crate::logcat::info(&format!(
                        "{name}: limit set at {} kbit, {} kbit got through, queue {} ms (flows {} ms, ping {probed:?}, ping RTT at most {most} ms)",
                        kbit(t), kbit(rate as f64), q.unwrap_or(0), e.queue_ms,
                    )),
                    (Some(t), None) => crate::logcat::info(&format!("{name}: limit released from {} kbit", kbit(t))),
                    _ => {}
                }
            }
            let rate = |t: Option<f64>| t.map_or(0, |t| t as u64);
            self.counters.target_down.store(rate(self.sched.down.target()), Ordering::Relaxed);
            self.counters.target_up.store(rate(self.sched.up.target()), Ordering::Relaxed);
        }
    }

    /// Takes the policy's latest rules; true if they changed.
    fn refresh_rules(&mut self) -> bool {
        let g = self.policy.generation();
        if g == self.seen {
            return false;
        }
        self.seen = g;
        self.rules = self.policy.rules();
        true
    }

    /// The policy's verdict on one of our flows now that its app is known: queued for
    /// tunnel-core if it is not the default (an allowed open flow needs none).
    fn judge(&mut self, flow: &Flow, uid: i32) {
        let Some(e) = self.flows.get_mut(flow) else { return };
        if !exempt(flow) {
            e.tier = self.rules.tier(uid);
        }
        let v = if exempt(flow) { Verdict::Allow } else { self.rules.verdict(uid) };
        if v == Verdict::Allow && self.rules.quic_to_tcp(flow, e.tier) {
            // Not blocked: refused (ICMP unreachable) so the app tries TCP at once, whose
            // windows and pace the scheduler holds far better than a policer can hold QUIC.
            if !e.rejected {
                e.rejected = true;
                e.held = false;
                self.counters.quic_to_tcp.fetch_add(1, Ordering::Relaxed);
                self.verdicts.push((*flow, Verdict::Reject));
            }
        } else if v == Verdict::Reject {
            if !e.rejected {
                e.rejected = true;
                e.held = false;
                self.counters.flows_blocked.fetch_add(1, Ordering::Relaxed);
                self.counters.app(uid).blocked.fetch_add(1, Ordering::Relaxed);
                self.verdicts.push((*flow, Verdict::Reject));
            }
        } else if e.held {
            e.held = false;
            self.verdicts.push((*flow, Verdict::Allow));
        }
    }

    /// Hands every answer in so far to its flow; with `wait`, until no question is left (tests).
    fn take_answers(&mut self, wait: bool) {
        while self.asking > 0 {
            let Some(rx) = self.answers.as_ref() else { return };
            let got = if wait { rx.recv().map_err(|_| TryRecvError::Disconnected) } else { rx.try_recv() };
            let Ok((id, flow, uid)) = got else { return };
            self.asking -= 1;
            if self.settle(id, &flow, uid) {
                self.judge(&flow, uid);
            }
        }
    }

    /// Gives a flow its app; true if the flow is still open.
    fn settle(&mut self, id: u64, flow: &Flow, uid: i32) -> bool {
        let app = self.counters.app(uid);
        app.flows_total.fetch_add(1, Ordering::Relaxed);
        let mut open = false;
        let (down, up) = match self.flows.get_mut(flow) {
            Some(e) if e.id == id => {
                open = true;
                app.open.fetch_add(1, Ordering::Relaxed);
                match std::mem::replace(&mut e.owner, Owner::Known(uid, app.clone())) {
                    Owner::Asking { down, up } => (down, up),
                    Owner::Known(..) => (0, 0),
                }
            }
            _ => self.closed_asking.remove(&id).unwrap_or_default(),
        };
        app.bytes_down.fetch_add(down, Ordering::Relaxed);
        app.bytes_up.fetch_add(up, Ordering::Relaxed);
        open
    }

    #[cfg(test)]
    fn wait_for_answers(&mut self) {
        self.take_answers(true);
    }
}

/// Smallest and largest receive buffer set on a held-back download (4 KB: about three
/// segments).
const MIN_RCVBUF: usize = 4 * 1024;
const MAX_RCVBUF: usize = 512 * 1024;
/// Given back to a download no longer held back (the kernel caps it at `rmem_max`).
const FREE_RCVBUF: usize = 4 << 20;

/// A download held back by its read budget still fills the link's queue if the kernel keeps
/// taking (and acknowledging) the server's data into a buffer of megabytes: what the server
/// has in flight beyond what the link carries in a round trip waits in the link's queue. So
/// its receive buffer (about the window the server sees) is set to its share of the target
/// (the target over the bulk downloads) for one round trip of its own handshake plus 100 ms.
/// Set again when the share moved by a fifth.
fn hold_back_receive_buffer(e: &mut Entry, fd: RawFd, share: Option<f64>) {
    if e.ramp && share.is_none() && e.tier == Tier::Latar {
        return; // growing by itself (ramp)
    }
    e.ramp = false;
    let want = match share {
        Some(t) => {
            let rtt_s = (e.rtt_ms + 100) as f64 / 1000.0;
            ((t * rtt_s) as usize).clamp(MIN_RCVBUF, MAX_RCVBUF)
        }
        None if e.rcvbuf != 0 && e.rcvbuf != FREE_RCVBUF => FREE_RCVBUF,
        None => return,
    };
    if e.rcvbuf != 0 && want * 4 < e.rcvbuf * 5 && want * 5 > e.rcvbuf * 4 {
        return;
    }
    e.rcvbuf = want;
    set_rcvbuf(e, fd, want);
}

/// A Latar download that starts before the scheduler has a target: its receive buffer (shared
/// among the bulk downloads), set at its first read once its app is known, doubled each second
/// the queue stays low until [`MAX_RCVBUF`], then [`FREE_RCVBUF`]. Other flows keep the
/// kernel's own (autotuned) buffer until a target: a `SO_RCVBUF` turns autotuning off for good.
/// At 256 kbit 16 KB is half a second of queue.
const RAMP_RCVBUF: usize = 16 * 1024;
/// A download capacity (bytes/s) above which a Latar flow keeps the SYN's window and its
/// window scale: 2 Mbit/s, where 64 KB a round trip starts to hold a flow back.
const FAST_DOWN: u64 = 256 * 1024;

/// Once a second for a flow in its ramp: a target took over, or a calm queue lets it double.
fn ramp(e: &mut Entry, limited: bool, calm: bool) {
    if limited || e.tier != Tier::Latar {
        e.ramp = false;
        return;
    }
    let Some(fd) = e.fd else { return };
    if !calm || e.down_sec == 0 {
        return; // only a window that was used and left the queue low proves the link has room
    }
    if e.rcvbuf >= MAX_RCVBUF {
        e.ramp = false;
        e.rcvbuf = FREE_RCVBUF;
    } else {
        e.rcvbuf = (e.rcvbuf * 2).min(MAX_RCVBUF);
    }
    set_rcvbuf(e, fd, e.rcvbuf);
}

/// Every upload starts with this send buffer, not the kernel's (which grows to megabytes): data
/// in it leaves at the link's pace whatever the write budget says, so a big one fills the
/// link's queue for many seconds before the scheduler can act.
const START_SNDBUF: usize = 64 * 1024;
const MIN_SNDBUF: usize = 4 * 1024;
const MAX_SNDBUF: usize = 1 << 20;

/// A Biasa or Latar upload's send buffer: its share of the rate (the target, or before one
/// twice the upload rate seen, which can still grow) for one round trip of its own plus
/// 100 ms. Set again when it moved by a fifth.
fn hold_back_send_buffer(e: &mut Entry, fd: RawFd, rate: f64) {
    if rate <= 0.0 {
        return;
    }
    let rtt_s = (e.rtt_ms + 100) as f64 / 1000.0;
    let want = ((rate * rtt_s) as usize).clamp(MIN_SNDBUF, MAX_SNDBUF);
    if want * 4 < e.sndbuf * 5 && want * 5 > e.sndbuf * 4 {
        return;
    }
    e.sndbuf = want;
    set_buffer(fd, libc::SO_SNDBUF, want);
}

/// Latar uploads before the scheduler has a target are paced by the kernel from their first
/// packet: all of them together at the upload ramp, which starts here and grows by half each
/// second uploads leave the queue low and moved at least [`RAMP_FOLLOWED`] of it (the pace held
/// them, not the link), until [`MAX_PACE`] (then [`RAMP_DONE`]: the link is not slow); with a queue it drops
/// to what got through times [`PACE_DRAIN`]. Doubling, or growing
/// whatever the rate, overshot slow links before the queue showed it (EDGE: 8 → 16 KB/s on a
/// 12.5 KB/s link, median ping 1.2 s).
/// Without it, the first window and slow start put seconds into a slow link's queue before
/// the first cut (EDGE, 100 kbit: 14.6 KB of initial window alone is 1.2 s), and what sits in
/// the send buffer by then cannot be taken back. 8 KB/s is 64 kbit. One ramp for the network,
/// not one per flow: a flow that pauses, or the next flow of the same upload, goes on from
/// where the link was found to have room.
const RAMP_PACE: u64 = 8 * 1024;
/// The ramp grows only while uploads moved at least this share of it: under it, the link held
/// them (an overshoot of a tenth shows here early), if the uploads' own queue grew too
/// ([`RAMP_QUEUE_MS`]): a small send buffer or a slow app also leaves the rate under the ramp,
/// and taking that for the link held 3G uploads at half the link..
const RAMP_FOLLOWED: f64 = 0.92;
/// Held by the link with no queue yet: the ramp drops to what got through times this.
const RAMP_UNDER: f64 = 0.95;
/// The uploads' own queue (srtt − min RTT) that tells the link held them.
const RAMP_QUEUE_MS: u32 = 40;
const MAX_PACE: u64 = 1 << 20;
const RAMP_DONE: u64 = u64::MAX;

/// With a target the pace sits this far above it: the write budget must stay what holds a
/// flow back, or the scheduler never sees it held and never tries a higher target (paced at the
/// target itself, uploads at 256 kbit got stuck at 74% of the link).
const PACE_OVER_TARGET: f64 = 1.25;

/// With a target, the pace stays under what the uplink carried last second times this, but
/// not under the target times [`PACE_FLOOR`].
const PACE_OVER_RATE: f64 = 1.1;
const PACE_FLOOR: f64 = 0.9;
/// With a queue on the uplink, the pace is what got through last second times this.
const PACE_DRAIN: f64 = 0.85;

/// No flow is paced below this (bytes/s): two full packets a second.
const MIN_PACE: u64 = 3000;

/// Ten segments: what Linux sends before its pacing starts (`tcp_update_skb_after_send`).
const FIRST_WINDOW: u64 = 10 * 1460;
/// What a paced flow may send at once of its first window: two segments, as TSO would.
const FIRST_BURST: u64 = 2 * 1460;

/// The pace of a flow's uploads, at each write: a Biasa or Latar upload is held near the upload
/// target (each flow near the whole target: the write budget shares it among tiers; the pace
/// only keeps the send buffer from going out faster than the link), a Latar one before any
/// target to its share of the ramp, any other is not paced. Set again when it moved by a tenth.
fn pace_upload(e: &mut Entry, fd: RawFd, target: Option<f64>, ramp: u64, bulk: usize, rate: u64, calm: bool) {
    let want = upload_pace(e.tier, target, ramp, bulk, rate, calm);
    if want == e.pace || (want != 0 && e.pace != 0 && want * 10 < e.pace * 11 && want * 11 > e.pace * 10) {
        return;
    }
    e.pace = want;
    set_pace(fd, want);
}

/// The pace [`pace_upload`] wants (bytes/s, 0: none).
fn upload_pace(tier: Tier, target: Option<f64>, ramp: u64, bulk: usize, rate: u64, calm: bool) -> u64 {
    match (tier, target) {
        (Tier::Utama, _) => 0,
        // A queue on the uplink: under what got through, so it drains now rather than after
        // the scheduler's next cut (which waits for the last one to show, seconds on EDGE).
        // Not under MIN_PACE: with little through last second (a queue from downloads, an
        // upload just starting) a segment every few seconds starved the uploads and their RTT.
        (_, Some(t)) if !calm && rate > 0 => ((t.min(rate as f64 * PACE_DRAIN)) as u64).max(MIN_PACE),
        // Not far over what the link carried either: a target above the link's rate (the
        // scheduler probing up) let a quarter more than the link into its queue (EDGE: 136 kbit
        // paced on 100). Never under most of the target: an upload that sent little last
        // second must be able to grow.
        (_, Some(t)) => {
            let carried = if rate > 0 { (rate as f64 * PACE_OVER_RATE).max(t * PACE_FLOOR) } else { f64::MAX };
            (t * PACE_OVER_TARGET).min(carried) as u64
        }
        (Tier::Latar, None) if ramp != 0 && ramp != RAMP_DONE => (ramp / bulk as u64).max(MIN_PACE),
        _ => 0,
    }
}

/// When to wake for a first window held back: the earlier of the two, unless the one set
/// already passed (kept, it hid every later flow's wake: `wake_in_ms` drops a past one).
fn next_wake(set: Option<u64>, next: u64, now: u64) -> u64 {
    match set {
        Some(w) if w > now => w.min(next),
        _ => next,
    }
}

/// `SO_MAX_PACING_RATE` (asm-generic, as on arm, arm64 and x86; the libc crate lacks it for
/// Android).
const SO_MAX_PACING_RATE: libc::c_int = 47;

/// `SO_MAX_PACING_RATE` in bytes/s, 0: none. Since Linux 4.13 TCP paces itself once it is set
/// (no `fq` qdisc needed).
fn set_pace(fd: RawFd, rate: u64) {
    let v: u32 = if rate == 0 { u32::MAX } else { rate.min(u32::MAX as u64 - 1) as u32 };
    // SAFETY: an int option on a socket tunnel-core keeps open while the flow is ours.
    unsafe {
        libc::setsockopt(fd, libc::SOL_SOCKET, SO_MAX_PACING_RATE, (&v as *const u32).cast(), 4);
    }
}

/// A receive buffer set again; on a flow whose buffer was set before `connect()`, the window
/// clamp too (it stays at the buffer of then otherwise).
fn set_rcvbuf(e: &Entry, fd: RawFd, bytes: usize) {
    set_buffer(fd, libc::SO_RCVBUF, bytes);
    if e.clamped {
        set_window_clamp(fd, bytes);
    }
}

fn set_window_clamp(fd: RawFd, bytes: usize) {
    let v = bytes.min(i32::MAX as usize) as libc::c_int;
    // SAFETY: as in set_buffer.
    unsafe {
        libc::setsockopt(fd, libc::IPPROTO_TCP, libc::TCP_WINDOW_CLAMP, (&v as *const libc::c_int).cast(), 4);
    }
}

fn set_buffer(fd: RawFd, opt: libc::c_int, bytes: usize) {
    let v = bytes as libc::c_int;
    // SAFETY: an int option on a socket tunnel-core keeps open while the flow is ours.
    unsafe {
        libc::setsockopt(fd, libc::SOL_SOCKET, opt, (&v as *const libc::c_int).cast(), 4);
    }
}

/// The resolver thread: one question at a time, in order.
fn spawn_resolver(counters: Arc<Counters>, mut resolve: Resolve, wake: Option<Wake>) -> (Sender<Ask>, Receiver<Answer>) {
    let (ask, questions) = channel::<Ask>();
    let (answer, answers) = channel::<Answer>();
    let run = move || {
        for (id, flow, held) in questions {
            let t = Instant::now();
            let uid = resolve(&flow);
            let us = t.elapsed().as_micros() as u64;
            let c = &counters;
            c.uid_us_total.fetch_add(us, Ordering::Relaxed);
            c.uid_us_max.fetch_max(us, Ordering::Relaxed);
            let uid = if uid < 0 {
                c.uid_unknown.fetch_add(1, Ordering::Relaxed);
                if flow.proto != PROTO_TCP {
                    c.uid_unknown_udp.fetch_add(1, Ordering::Relaxed);
                }
                UNKNOWN_UID
            } else {
                c.uid_known.fetch_add(1, Ordering::Relaxed);
                uid
            };
            if answer.send((id, flow, uid)).is_err() {
                return;
            }
            if held && let Some(w) = &wake {
                w();
            }
        }
    };
    // Without the thread every flow stays unknown: the question's sender drops with the closure
    // and take_answers sees the channel closed.
    let _ = std::thread::Builder::new().name("np-uid".into()).spawn(run);
    (ask, answers)
}

impl FlowHooks for CountingHooks {
    fn on_open(&mut self, flow: &Flow, _now: u64) -> Verdict {
        self.take_answers(false);
        self.refresh_rules();
        let id = self.next_id;
        self.next_id += 1;
        // A TCP flow also waits for its app (a few ms) while any app is Latar: the window its SYN
        // advertises and the pace of its first packets are set before connect(), and only for
        // Latar (see before_connect).
        // So does QUIC, which a Latar app is made to leave for TCP (see Rules::quic_to_tcp).
        let hold = (self.rules.active()
            || (flow.proto == PROTO_TCP && self.rules.has_latar())
            || (is_quic(flow) && self.rules.tcp_for_latar && self.rules.has_latar()))
            && !exempt(flow);
        let owner = match &self.ask {
            Some(ask) if ask.send((id, *flow, hold)).is_ok() => {
                self.asking += 1;
                Owner::Asking { down: 0, up: 0 }
            }
            _ => {
                if hold && self.rules.verdict(UNKNOWN_UID) == Verdict::Reject {
                    // Nobody to ask, and strict: refused before anything opens.
                    self.counters.flows_blocked.fetch_add(1, Ordering::Relaxed);
                    self.counters.app(UNKNOWN_UID).blocked.fetch_add(1, Ordering::Relaxed);
                    return Verdict::Reject;
                }
                let app = self.counters.app(UNKNOWN_UID);
                app.flows_total.fetch_add(1, Ordering::Relaxed);
                app.open.fetch_add(1, Ordering::Relaxed);
                Owner::Known(UNKNOWN_UID, app)
            }
        };
        // A flow between the same two ends that is still here (it cannot be, but if so) loses
        // its later bytes to the total only.
        let held = hold && matches!(owner, Owner::Asking { .. });
        let e = Entry {
            id,
            owner,
            fd: None,
            sent: false,
            next_sample: 0,
            next_rcv: 0,
            acked: 0,
            written: 0,
            connected_at: 0,
            min_rtt_us: 0,
            uploading: false,
            tier: if exempt(flow) { Tier::Utama } else { Tier::Biasa },
            rcvbuf: 0,
            rtt_ms: 0,
            sndbuf: 0,
            ramp: false,
            clamped: false,
            pace: 0,
            down_sec: 0,
            up_sec: 0,
            held,
            rejected: false,
        };
        self.flows.insert(*flow, e);
        self.counters.open(flow).fetch_add(1, Ordering::Relaxed);
        self.counters.flows_total.fetch_add(1, Ordering::Relaxed);
        if held { Verdict::Hold } else { Verdict::Allow }
    }

    fn take_verdicts(&mut self, now: u64, out: &mut Vec<(Flow, Verdict)>) {
        self.take_answers(false);
        self.counters.now_ms.store(now, Ordering::Relaxed);
        // Asked every turn of the loop (at least four times a second): the estimator's clock.
        let network = self.counters.network.load(Ordering::Acquire);
        if network != self.network {
            self.network = network;
            self.rec.reset_estimator();
            self.sched.reset();
            self.prober.reset();
            self.up_ramp = 0;
            self.up_ramp_held = false;
            self.latar_acked = 0;
            self.rate_up = 0;
            self.up_calm = true;
            self.bulk_server = None;
        }
        let server = self.bulk_server.filter(|&(_, at)| now < at + 2000).map(|s| s.0);
        self.prober.turn(server, now);
        self.sweep_acked(now);
        self.rec.tick(now, &self.counters.seconds);
        self.publish(now);
        if self.refresh_rules() {
            // Open flows of an app blocked now are reset; held ones wait for their answer.
            let known: Vec<(Flow, i32)> = self
                .flows
                .iter()
                .filter_map(|(f, e)| match e.owner {
                    Owner::Known(uid, _) => Some((*f, uid)),
                    Owner::Asking { .. } => None,
                })
                .collect();
            for (f, uid) in known {
                self.judge(&f, uid);
            }
        }
        out.append(&mut self.verdicts);
    }

    fn on_connected(&mut self, flow: &Flow, fd: RawFd, now: u64) {
        if let Some(e) = self.flows.get_mut(flow) {
            e.fd = Some(fd);
            e.connected_at = now;
            let t = e.tcp_info().unwrap_or_default();
            e.acked = t.bytes_acked.unwrap_or_default();
            e.rtt_ms = t.min_rtt_us.max(t.rtt_us) / 1000;
        }
    }

    fn on_bytes(&mut self, flow: &Flow, dir: Direction, n: usize, now: u64) {
        self.take_answers(false);
        self.sweep_acked(now);
        let n = n as u64;
        let down = dir == Direction::Inbound;
        let total = if down { &self.counters.bytes_down } else { &self.counters.bytes_up };
        total.fetch_add(n, Ordering::Relaxed);
        let log = &self.counters.seconds;
        let Some(e) = self.flows.get_mut(flow) else { return };
        let uid = e.uid();
        self.rec.bytes(now, uid, down, n, log);
        let lane = if down { &mut self.sched.down } else { &mut self.sched.up };
        lane.spend(e.tier, n, now);
        *(if down { &mut e.down_sec } else { &mut e.up_sec }) += n;
        if !down {
            e.written += n;
        }
        if e.tier != Tier::Utama && self.prober.usable(&flow.remote.ip()) {
            *self.bulk_by_server.entry(flow.remote.ip()).or_default() += n;
            self.prober.seed(flow.remote.ip(), e.rtt_ms);
        }
        if e.fd.is_some() {
            if e.sent && now >= e.next_sample {
                // It wrote since the last sample: its RTT is fresh, and what the server
                // acknowledged since is upload that really left.
                e.sent = false;
                e.next_sample = now + SAMPLE_EVERY_MS;
                if let Some(t) = e.tcp_info()
                    && t.rtt_us > 0
                {
                    self.rec.rtt(now, uid, t.rtt_us, t.min_rtt_us, log);
                }
            } else if down && now >= e.next_rcv {
                // Data coming in: the receiver's RTT estimate is fresh (a download's own RTT
                // is not). Against the RTT of the handshake: a download fills the queue from
                // its start, so its own lowest receiver RTT already has the queue in it.
                e.next_rcv = now + SAMPLE_EVERY_MS;
                if let Some(t) = e.tcp_info()
                    && t.rcv_rtt_us > 0
                    && t.min_rtt_us > 0
                {
                    self.rec.queue(now, t.rcv_rtt_us.saturating_sub(t.min_rtt_us), log);
                }
            }
        }
        e.sent |= !down;
        e.uploading |= !down;
        match &mut e.owner {
            Owner::Known(_, app) => {
                let c = if down { &app.bytes_down } else { &app.bytes_up };
                c.fetch_add(n, Ordering::Relaxed);
            }
            Owner::Asking { down: d, up: u } => *(if down { d } else { u }) += n,
        }
        self.publish(now);
    }

    /// Before the handshake: uploads start with [`START_SNDBUF`] at most, or their share of
    /// the upload target (a send buffer set now can still grow later). Never the receive
    /// buffer: a `SO_RCVBUF` set before `connect()` locks the window scale at 0 and the window
    /// clamp at that size for the flow's whole life (a flow that turns out Utama, or a link that
    /// turns out fast, could never move more than 64 KB a round trip); it is set at a read.
    fn before_connect(&mut self, flow: &Flow, fd: RawFd, _now: u64) {
        let Some(e) = self.flows.get_mut(flow) else { return };
        if e.tier == Tier::Utama {
            return;
        }
        let rtt_s = (self.base_rtt_ms + 100) as f64 / 1000.0;
        let snd = self.sched.up.target().map_or(START_SNDBUF, |t| {
            ((t / (self.bulk_up + 1) as f64 * rtt_s) as usize).clamp(MIN_SNDBUF, START_SNDBUF)
        });
        set_buffer(fd, libc::SO_SNDBUF, snd);
        e.sndbuf = snd;
        if e.tier != Tier::Latar {
            return;
        }
        // A Latar flow (its app known: held by on_open until then). Its uploads are paced from
        // the first packet, and unless the link is known to be fast, its downloads start with
        // a small window: the SYN's (about 64 KB) cannot be taken back later, and on a slow
        // link it is seconds of queue before the first cut. That buffer locks the window scale
        // at 0 (64 KB a round trip at most, enough for a Latar flow on a link this slow);
        // the window clamp is raised with the buffer later.
        if self.up_ramp == 0 && self.sched.up.target().is_none() {
            self.up_ramp = RAMP_PACE;
        }
        pace_upload(e, fd, self.sched.up.target(), self.up_ramp, self.bulk_up + 1, self.rate_up, self.up_calm);
        if self.cap_down < FAST_DOWN {
            let want = match self.sched.down.target() {
                Some(t) => ((t / (self.bulk_down + 1) as f64 * rtt_s) as usize).clamp(MIN_RCVBUF, MAX_RCVBUF),
                None => {
                    e.ramp = true;
                    (RAMP_RCVBUF / (self.bulk_down + 1)).max(MIN_RCVBUF)
                }
            };
            // The window scale is chosen at the SYN from min(window clamp, rmem_max): a large clamp
            // first keeps it, so the window can still grow when the buffer is given back (a small
            // buffer alone set it to 0: 64 KB a round trip for good, ±32 Mbit/s on Wi-Fi at 16 ms,
            // with a capacity not measured yet). The kernel lowers the clamp to the buffer after
            // the handshake; set_rcvbuf raises both.
            set_window_clamp(fd, FREE_RCVBUF);
            set_buffer(fd, libc::SO_RCVBUF, want);
            e.rcvbuf = want;
            e.clamped = true;
        }
    }

    fn read_budget(&mut self, flow: &Flow, now: u64) -> usize {
        let Some(e) = self.flows.get_mut(flow) else { return usize::MAX };
        let budget = self.sched.down.budget(e.tier, now);
        e.note_held(budget, now);
        if let Some(fd) = e.fd {
            let share = self.sched.down.target().filter(|_| e.tier != Tier::Utama).map(|t| t / self.bulk_down as f64);
            if share.is_none() && e.tier == Tier::Latar && e.rcvbuf == 0 {
                // A Latar download before any target: its first reads, once its app is known.
                e.ramp = true;
                e.rcvbuf = (RAMP_RCVBUF / (self.bulk_down + 1)).max(MIN_RCVBUF);
                set_buffer(fd, libc::SO_RCVBUF, e.rcvbuf);
            }
            hold_back_receive_buffer(e, fd, share);
        }
        budget
    }

    fn write_budget(&mut self, flow: &Flow, now: u64) -> usize {
        let Some(e) = self.flows.get_mut(flow) else { return usize::MAX };
        if let Some(fd) = e.fd
            && e.tier == Tier::Utama
            && e.sndbuf < START_SNDBUF
        {
            // Started small before its app was known (before_connect): Utama is never held.
            set_buffer(fd, libc::SO_SNDBUF, START_SNDBUF);
            e.sndbuf = START_SNDBUF;
        } else if let Some(fd) = e.fd
            && e.tier != Tier::Utama
        {
            // Before a target: room for twice the rate seen, which may still grow.
            let (rate, room) = match self.sched.up.target() {
                Some(t) => (t, 1.0),
                None => (self.ewma_up as f64, 2.0),
            };
            hold_back_send_buffer(e, fd, rate * room / self.bulk_up as f64);
        }
        if let Some(fd) = e.fd {
            if self.up_ramp == 0 && e.tier == Tier::Latar && self.sched.up.target().is_none() {
                self.up_ramp = RAMP_PACE; // the first Latar upload before a target
            }
            pace_upload(e, fd, self.sched.up.target(), self.up_ramp, self.bulk_up, self.rate_up, self.up_calm);
        }
        let mut budget = self.sched.up.budget(e.tier, now);
        e.note_held(budget, now);
        // Linux paces nothing before its tenth data segment: a paced flow's first window would
        // leave at once (14.6 KB: 1.2 s of queue on EDGE). Until then it gets what its pace
        // allows since connect().
        if e.pace > 0 && e.written < FIRST_WINDOW {
            let allowed = (e.pace * now.saturating_sub(e.connected_at) / 1000 + FIRST_BURST).min(FIRST_WINDOW);
            let room = allowed.saturating_sub(e.written) as usize;
            if room < budget {
                budget = room;
                let next = now + (FIRST_BURST * 1000 / e.pace).max(10);
                self.first_window_wake = Some(next_wake(self.first_window_wake, next, now));
            }
        }
        budget
    }

    fn on_dropped(&mut self, _flow: &Flow, dir: Direction, n: usize, _now: u64) {
        let c = if dir == Direction::Inbound { &self.counters.udp_dropped } else { &self.counters.udp_dropped_up };
        c.fetch_add(n as u64, Ordering::Relaxed);
    }

    fn wake_in_ms(&self, now: u64) -> Option<u64> {
        let first = self.first_window_wake.filter(|&w| w > now).map(|w| w - now);
        match (self.sched.wake_in_ms(now), first) {
            (Some(a), Some(b)) => Some(a.min(b)),
            (a, b) => a.or(b),
        }
    }

    fn on_close(&mut self, flow: &Flow) {
        self.take_answers(false);
        match self.flows.remove(flow) {
            Some(Entry { owner: Owner::Known(_, app), .. }) => {
                app.open.fetch_sub(1, Ordering::Relaxed);
            }
            Some(Entry { id, owner: Owner::Asking { down, up }, .. }) => {
                self.closed_asking.insert(id, (down, up));
            }
            None => {}
        }
        self.counters.open(flow).fetch_sub(1, Ordering::Relaxed);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use tunnel_core::packet::PROTO_UDP;

    fn flow(proto: u8, port: u16) -> Flow {
        Flow { proto, app: format!("10.111.222.1:{port}").parse().unwrap(), remote: "93.184.216.34:443".parse().unwrap() }
    }

    fn app(c: &Counters, uid: i32) -> [u64; 4] {
        let apps = c.apps.lock().unwrap();
        let a = &apps[&uid];
        [a.bytes_down.load(Ordering::Relaxed), a.bytes_up.load(Ordering::Relaxed), a.flows_total.load(Ordering::Relaxed), a.open.load(Ordering::Relaxed)]
    }

    /// Even ports belong to uid 10100, odd ones to 10200, UDP to nobody. Each answer waits for
    /// a go from the test, so the test decides when it comes.
    fn hooks(c: &Arc<Counters>) -> (CountingHooks, Sender<()>) {
        let (go, gate) = channel::<()>();
        let gate = Mutex::new(gate);
        let resolve: Resolve = Box::new(move |f| {
            gate.lock().unwrap().recv().unwrap();
            match (f.proto, f.app.port() % 2) {
                (PROTO_UDP, _) => -1,
                (_, 0) => 10100,
                _ => 10200,
            }
        });
        (CountingHooks::new(c.clone(), Some(resolve)), go)
    }

    #[test]
    fn a_first_window_wake_that_passed_gives_way_to_the_next() {
        assert_eq!(next_wake(None, 1040, 1000), 1040);
        assert_eq!(next_wake(Some(1020), 1040, 1000), 1020, "the earlier one still to come");
        assert_eq!(next_wake(Some(1060), 1040, 1000), 1040);
        assert_eq!(next_wake(Some(1010), 50_040, 50_000), 50_040, "a past one is replaced");
    }

    #[test]
    fn a_draining_uplink_paces_no_upload_under_min_pace() {
        let t = Some(16_000.0);
        assert_eq!(upload_pace(Tier::Biasa, t, 0, 1, 200, false), MIN_PACE, "little got through");
        assert_eq!(upload_pace(Tier::Latar, t, 0, 1, 10_000, false), 8500, "under what got through");
        assert_eq!(upload_pace(Tier::Utama, t, 0, 1, 200, false), 0, "Utama is never paced");
    }

    #[test]
    fn bytes_before_the_answer_go_to_the_app_after_it() {
        let c = Arc::new(Counters::default());
        let (mut h, go) = hooks(&c);
        let (a, b, u) = (flow(PROTO_TCP, 40000), flow(PROTO_TCP, 40001), flow(PROTO_UDP, 40002));
        for f in [a, b, u] {
            assert_eq!(h.on_open(&f, 0), Verdict::Allow, "the flow does not wait for its app");
        }
        h.on_bytes(&a, Direction::Inbound, 1000, 0);
        h.on_bytes(&a, Direction::Outbound, 10, 0);
        h.on_bytes(&b, Direction::Inbound, 5, 0);
        h.on_bytes(&u, Direction::Outbound, 7, 0);
        h.on_close(&a); // closed before its answer
        assert!(c.apps.lock().unwrap().is_empty(), "no app known yet");
        assert_eq!(c.bytes_down.load(Ordering::Relaxed), 1005, "the totals do not wait");

        for _ in 0..3 {
            go.send(()).unwrap();
        }
        h.wait_for_answers();
        assert_eq!(app(&c, 10100), [1000, 10, 1, 0], "closed: its bytes still go to its app");
        assert_eq!(app(&c, 10200), [5, 0, 1, 1]);
        assert_eq!(app(&c, UNKNOWN_UID), [0, 7, 1, 1]);
        assert_eq!((c.uid_known.load(Ordering::Relaxed), c.uid_unknown.load(Ordering::Relaxed)), (2, 1));
        assert_eq!(c.uid_unknown_udp.load(Ordering::Relaxed), 1);
        assert_eq!((c.tcp_open.load(Ordering::Relaxed), c.udp_open.load(Ordering::Relaxed)), (1, 1));

        // Known now: bytes go straight to the app. The same app again: its counters go on.
        h.on_bytes(&b, Direction::Inbound, 1, 0);
        h.on_close(&b);
        assert_eq!(app(&c, 10200), [6, 0, 1, 0]);
        let a2 = flow(PROTO_TCP, 40010);
        h.on_open(&a2, 0);
        go.send(()).unwrap();
        h.wait_for_answers();
        h.on_bytes(&a2, Direction::Inbound, 1, 0);
        assert_eq!(app(&c, 10100), [1001, 10, 2, 1]);
    }

    #[test]
    fn a_late_answer_for_a_flow_gone_and_back_goes_to_the_right_one() {
        let c = Arc::new(Counters::default());
        let (mut h, go) = hooks(&c);
        let a = flow(PROTO_TCP, 40000);
        h.on_open(&a, 0);
        h.on_bytes(&a, Direction::Inbound, 100, 0);
        h.on_close(&a);
        h.on_open(&a, 0); // the same two ends again, before the first answer
        h.on_bytes(&a, Direction::Inbound, 1, 0);
        go.send(()).unwrap();
        go.send(()).unwrap();
        h.wait_for_answers();
        assert_eq!(app(&c, 10100), [101, 0, 2, 1]);
    }

    #[test]
    fn on_an_old_kernel_upload_and_rtt_are_still_measured() {
        // Linux 3.18's tcp_info: no bytes_acked, no min_rtt.
        crate::field::TCP_INFO_LEN.set(104);
        use std::io::{Read, Write};
        use std::net::{TcpListener, TcpStream};
        use std::os::fd::AsRawFd;
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let mut up = TcpStream::connect(server.local_addr().unwrap()).unwrap();
        let (mut srv, _) = server.accept().unwrap();
        let c = Arc::new(Counters::default());
        let mut h = CountingHooks::new(c.clone(), None);
        let f = flow(PROTO_TCP, 1);
        h.on_open(&f, 0);
        h.on_connected(&f, up.as_raw_fd(), 0);
        up.write_all(&[7u8; 3000]).unwrap();
        h.on_bytes(&f, Direction::Outbound, 3000, 10);
        let mut b = [0u8; 3000];
        srv.read_exact(&mut b).unwrap();
        srv.write_all(b"ok").unwrap();
        up.read_exact(&mut b[..2]).unwrap();
        std::thread::sleep(std::time::Duration::from_millis(20)); // the last ACK
        h.on_bytes(&f, Direction::Inbound, 2, 30); // an RTT sample
        h.on_bytes(&f, Direction::Inbound, 1, 1000); // rolls the second: acknowledged swept
        let up = crate::engine::lock(&c.estimate).rate_up;
        crate::field::TCP_INFO_LEN.set(256);
        assert_eq!(up, 3000, "acknowledged: written less the send queue");
        let s = c.seconds.take();
        assert!(s[0].rtt_samples == 1 && s[0].min_rtt_us > 0, "{s:?}");
    }

    #[test]
    fn a_flow_that_wrote_gets_an_rtt_sample_at_most_once_a_second() {
        use std::io::{Read, Write};
        use std::net::{TcpListener, TcpStream};
        use std::os::fd::AsRawFd;
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let mut up = TcpStream::connect(server.local_addr().unwrap()).unwrap();
        let (mut srv, _) = server.accept().unwrap();
        let mut b = [0u8; 2];
        up.write_all(b"hi").unwrap(); // gives the socket an RTT
        srv.read_exact(&mut b).unwrap();
        srv.write_all(b"ok").unwrap();
        up.read_exact(&mut b).unwrap();

        let c = Arc::new(Counters::default());
        let mut h = CountingHooks::new(c.clone(), None);
        let (f, g) = (flow(PROTO_TCP, 1), flow(PROTO_TCP, 2));
        h.on_open(&f, 0);
        h.on_open(&g, 0);
        h.on_connected(&f, up.as_raw_fd(), 0);
        h.on_connected(&g, up.as_raw_fd(), 0);
        h.on_bytes(&g, Direction::Inbound, 5000, 10); // a download that never wrote: no sample
        h.on_bytes(&f, Direction::Outbound, 2, 10);
        h.on_bytes(&f, Direction::Inbound, 2, 30); // its answer: sampled
        h.on_bytes(&f, Direction::Outbound, 2, 500);
        h.on_bytes(&f, Direction::Inbound, 2, 600); // too soon after the last
        h.on_bytes(&g, Direction::Inbound, 1, 2000); // rolls the second over
        let s = c.seconds.take();
        assert_eq!(s.len(), 1);
        assert_eq!((s[0].bytes_down, s[0].bytes_up), (5004, 4));
        assert_eq!(s[0].rtt_samples, 1);
        assert_eq!(s[0].rtt_max_uid, UNKNOWN_UID);
        assert!(s[0].rtt_max_us > 0 && s[0].min_rtt_us > 0);
        h.on_bytes(&f, Direction::Inbound, 1, 2100); // it wrote at 500: sampled again
        h.on_bytes(&g, Direction::Inbound, 1, 3000);
        assert_eq!(c.seconds.take()[0].rtt_samples, 1);
    }

    #[test]
    fn an_app_is_held_only_when_its_budget_ran_out() {
        let c = Arc::new(Counters::default());
        let p = Arc::new(Policy::default());
        p.set(Rules { utama: [10100].into(), latar: [10200].into(), ..Rules::default() });
        let resolve: Resolve = Box::new(|f| if f.app.port() % 2 == 0 { 10100 } else { 10200 });
        let mut h = CountingHooks::with_policy(c.clone(), Some(resolve), p, None);
        let (utama, latar) = (flow(PROTO_TCP, 40000), flow(PROTO_TCP, 40001));
        h.on_open(&utama, 0);
        h.on_open(&latar, 0);
        h.wait_for_answers();
        verdicts(&mut h);
        let held = |uid| c.apps.lock().unwrap()[&uid].held_at.load(Ordering::Relaxed);
        h.read_budget(&latar, 100);
        assert_eq!(held(10200), 0, "nothing limited: nothing held");
        h.sched.down.limit(10_000.0, 100);
        h.read_budget(&utama, 200);
        assert_eq!(held(10100), 0, "Utama is never held");
        h.read_budget(&latar, 200);
        assert_eq!(held(10200), 201, "limited, and the bucket starts empty");
        h.write_budget(&latar, 300);
        assert_eq!(held(10200), 201, "uploads are not limited");
        h.read_budget(&latar, 2000);
        assert_eq!(held(10200), 201, "a second later the bucket has room: not held again");
    }

    fn policy(blocked: &[i32], strict: bool) -> Arc<Policy> {
        let p = Arc::new(Policy::default());
        p.set(Rules { blocked: blocked.iter().copied().collect(), strict, ..Rules::default() });
        p
    }

    fn verdicts(h: &mut CountingHooks) -> Vec<(Flow, Verdict)> {
        let mut v = Vec::new();
        h.take_verdicts(0, &mut v);
        v
    }

    #[test]
    fn a_blocked_apps_flow_waits_then_is_rejected() {
        let c = Arc::new(Counters::default());
        let woken = Arc::new(AtomicU64::new(0));
        let w = woken.clone();
        let wake: Wake = Box::new(move || {
            w.fetch_add(1, Ordering::SeqCst);
        });
        let resolve: Resolve = Box::new(|f| if f.app.port() % 2 == 0 { 10100 } else { 10200 });
        let mut h = CountingHooks::with_policy(c.clone(), Some(resolve), policy(&[10100], false), Some(wake));
        let (blocked, allowed) = (flow(PROTO_TCP, 40000), flow(PROTO_TCP, 40001));
        let mut dns = flow(PROTO_UDP, 40003);
        dns.remote.set_port(53);
        assert_eq!(h.on_open(&blocked, 0), Verdict::Hold);
        assert_eq!(h.on_open(&allowed, 0), Verdict::Hold);
        assert_eq!(h.on_open(&dns, 0), Verdict::Allow, "DNS never waits");
        h.wait_for_answers();
        assert_eq!(woken.load(Ordering::SeqCst), 2, "the loop is woken for each held flow");
        assert_eq!(verdicts(&mut h), [(blocked, Verdict::Reject), (allowed, Verdict::Allow)]);
        assert!(verdicts(&mut h).is_empty(), "once");
        h.on_close(&blocked); // the stack closes it
        assert_eq!(c.flows_blocked.load(Ordering::Relaxed), 1);
        assert_eq!(app(&c, 10100)[2], 1);
        assert_eq!(c.apps.lock().unwrap()[&10100].blocked.load(Ordering::Relaxed), 1);
    }

    #[test]
    fn a_latar_apps_quic_goes_to_tcp() {
        let c = Arc::new(Counters::default());
        let p = Arc::new(Policy::default());
        p.set(Rules { latar: [10200].into(), tcp_for_latar: true, ..Rules::default() });
        // Even ports belong to 10100 (Biasa), odd ones to 10200 (Latar).
        let resolve: Resolve = Box::new(|f| if f.app.port() % 2 == 0 { 10100 } else { 10200 });
        let mut h = CountingHooks::with_policy(c.clone(), Some(resolve), p.clone(), None);
        let quic = |port| flow(PROTO_UDP, port); // the helper's server port is 443
        let mut game = flow(PROTO_UDP, 40003);
        game.remote.set_port(27015);
        let (biasa, latar) = (quic(40000), quic(40001));
        assert_eq!(h.on_open(&biasa, 0), Verdict::Hold, "QUIC waits for its app");
        assert_eq!(h.on_open(&latar, 0), Verdict::Hold);
        assert_eq!(h.on_open(&game, 0), Verdict::Allow, "other UDP does not wait");
        h.wait_for_answers();
        assert_eq!(verdicts(&mut h), [(biasa, Verdict::Allow), (latar, Verdict::Reject)]);
        h.on_close(&latar);
        assert_eq!(c.quic_to_tcp.load(Ordering::Relaxed), 1);
        assert_eq!(c.flows_blocked.load(Ordering::Relaxed), 0, "not counted as blocked");

        // Off: Latar keeps QUIC, and nothing waits for it.
        p.set(Rules { latar: [10200].into(), ..Rules::default() });
        let again = quic(40005);
        assert_eq!(h.on_open(&again, 0), Verdict::Allow);
        h.wait_for_answers();
        assert!(verdicts(&mut h).is_empty());
    }

    #[test]
    fn udp_upload_over_the_budget_is_counted() {
        let c = Arc::new(Counters::default());
        let mut h = CountingHooks::new(c.clone(), None);
        let f = flow(PROTO_UDP, 40000);
        h.on_open(&f, 0);
        h.on_dropped(&f, Direction::Outbound, 1200, 0);
        h.on_dropped(&f, Direction::Inbound, 300, 0);
        assert_eq!((c.udp_dropped_up.load(Ordering::Relaxed), c.udp_dropped.load(Ordering::Relaxed)), (1200, 300));
    }

    #[test]
    fn blocking_an_app_resets_its_open_flows() {
        let c = Arc::new(Counters::default());
        let p = policy(&[], false);
        let resolve: Resolve = Box::new(|_| 10100);
        let mut h = CountingHooks::with_policy(c.clone(), Some(resolve), p.clone(), None);
        let f = flow(PROTO_TCP, 40000);
        assert_eq!(h.on_open(&f, 0), Verdict::Allow, "nothing blocked: no waiting");
        h.wait_for_answers();
        assert!(verdicts(&mut h).is_empty());
        p.set(Rules { blocked: [10100].into(), ..Rules::default() });
        assert_eq!(verdicts(&mut h), [(f, Verdict::Reject)]);
        assert!(verdicts(&mut h).is_empty());
        p.set(Rules { blocked: [10100, 10200].into(), ..Rules::default() });
        assert!(verdicts(&mut h).is_empty(), "not twice");
        assert_eq!(c.flows_blocked.load(Ordering::Relaxed), 1);
    }

    #[test]
    fn strict_without_a_resolver_refuses_at_once() {
        let c = Arc::new(Counters::default());
        let mut h = CountingHooks::with_policy(c.clone(), None, policy(&[], true), None);
        assert_eq!(h.on_open(&flow(PROTO_TCP, 1), 0), Verdict::Reject);
        assert_eq!(c.tcp_open.load(Ordering::Relaxed), 0, "never opened");
        let mut h = CountingHooks::with_policy(c.clone(), None, policy(&[10100], false), None);
        assert_eq!(h.on_open(&flow(PROTO_TCP, 1), 0), Verdict::Allow, "not strict: fail-open");
    }

    #[test]
    fn without_a_resolver_every_flow_is_unknown_at_once() {
        let c = Arc::new(Counters::default());
        let mut h = CountingHooks::new(c.clone(), None);
        let f = flow(PROTO_TCP, 1);
        h.on_open(&f, 0);
        h.on_bytes(&f, Direction::Inbound, 3, 0);
        assert_eq!(app(&c, UNKNOWN_UID), [3, 0, 1, 1]);
        assert_eq!((c.uid_known.load(Ordering::Relaxed), c.uid_unknown.load(Ordering::Relaxed)), (0, 0));
    }
}
