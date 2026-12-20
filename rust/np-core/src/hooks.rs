//! Roketnas's say in each flow ([`FlowHooks`]). For now every flow is allowed and read as fast as
//! the app takes it. The hooks find out which app owns each new flow (M2) and count what goes
//! through, in total and per app.
//!
//! Finding the app is slow: `getConnectionOwnerUid` is a binder call reached through JNA, 2–3 ms
//! on the test phone and up to 20 ms, far too long for the loop to wait on every new flow. So a
//! thread of its own asks, and the flow goes on meanwhile: its bytes are kept aside and handed
//! to its app once the answer comes back. (Holding a flow until its app is known, which BLOCK
//! needs, is for tunnel-core: M3.)
//!
//! The hooks also log each second's traffic and upstream RTT for the field test (M2.5, see
//! [`crate::field`]).
//!
//! The counters are atomics shared with [`crate::engine::NpEngine`], so Kotlin can read them
//! without waiting for the loop. They are touched once per socket read or write, not per packet.
//! The table of apps is behind a mutex, taken only when a flow's app becomes known (and by
//! Kotlin's reads).

use crate::field::{ASKING_UID, Recorder, SAMPLE_EVERY_MS, SecondLog, tcp_rtt};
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

/// One app's traffic since the tunnel started.
#[derive(Debug, Default)]
pub struct AppCounters {
    pub bytes_down: AtomicU64,
    pub bytes_up: AtomicU64,
    pub flows_total: AtomicU64,
    pub open: AtomicU64,
}

/// What the hooks have seen since the tunnel started.
#[derive(Debug, Default)]
pub struct Counters {
    pub tcp_open: AtomicU64,
    pub udp_open: AtomicU64,
    pub flows_total: AtomicU64,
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
}

impl Entry {
    fn uid(&self) -> i32 {
        match self.owner {
            Owner::Known(uid, _) => uid,
            Owner::Asking { .. } => ASKING_UID,
        }
    }
}

/// A question for the resolver thread and its answer.
type Ask = (u64, Flow);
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
}

impl CountingHooks {
    /// Without `resolve`, every flow counts as [`UNKNOWN_UID`]'s at once. With it, a thread
    /// named `np-uid` asks; it ends when the hooks are dropped.
    pub fn new(counters: Arc<Counters>, resolve: Option<Resolve>) -> Self {
        let (ask, answers) = match resolve {
            Some(r) => {
                let (ask, answers) = spawn_resolver(counters.clone(), r);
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
        }
    }

    /// Hands every answer in so far to its flow; with `wait`, until no question is left (tests).
    fn take_answers(&mut self, wait: bool) {
        while self.asking > 0 {
            let Some(rx) = self.answers.as_ref() else { return };
            let got = if wait { rx.recv().map_err(|_| TryRecvError::Disconnected) } else { rx.try_recv() };
            let Ok((id, flow, uid)) = got else { return };
            self.asking -= 1;
            self.settle(id, &flow, uid);
        }
    }

    fn settle(&mut self, id: u64, flow: &Flow, uid: i32) {
        let app = self.counters.app(uid);
        app.flows_total.fetch_add(1, Ordering::Relaxed);
        let (down, up) = match self.flows.get_mut(flow) {
            Some(e) if e.id == id => {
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
    }

    #[cfg(test)]
    fn wait_for_answers(&mut self) {
        self.take_answers(true);
    }
}

/// The resolver thread: one question at a time, in order.
fn spawn_resolver(counters: Arc<Counters>, mut resolve: Resolve) -> (Sender<Ask>, Receiver<Answer>) {
    let (ask, questions) = channel::<Ask>();
    let (answer, answers) = channel::<Answer>();
    let run = move || {
        for (id, flow) in questions {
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
        let id = self.next_id;
        self.next_id += 1;
        let owner = match &self.ask {
            Some(ask) if ask.send((id, *flow)).is_ok() => {
                self.asking += 1;
                Owner::Asking { down: 0, up: 0 }
            }
            _ => {
                let app = self.counters.app(UNKNOWN_UID);
                app.flows_total.fetch_add(1, Ordering::Relaxed);
                app.open.fetch_add(1, Ordering::Relaxed);
                Owner::Known(UNKNOWN_UID, app)
            }
        };
        // A flow between the same two ends that is still here (it cannot be, but if so) loses
        // its later bytes to the total only.
        self.flows.insert(*flow, Entry { id, owner, fd: None, sent: false, next_sample: 0 });
        self.counters.open(flow).fetch_add(1, Ordering::Relaxed);
        self.counters.flows_total.fetch_add(1, Ordering::Relaxed);
        Verdict::Allow
    }

    fn on_connected(&mut self, flow: &Flow, fd: RawFd, _now: u64) {
        if let Some(e) = self.flows.get_mut(flow) {
            e.fd = Some(fd);
        }
    }

    fn on_bytes(&mut self, flow: &Flow, dir: Direction, n: usize, now: u64) {
        self.take_answers(false);
        let n = n as u64;
        let down = dir == Direction::Inbound;
        let total = if down { &self.counters.bytes_down } else { &self.counters.bytes_up };
        total.fetch_add(n, Ordering::Relaxed);
        let log = &self.counters.seconds;
        let Some(e) = self.flows.get_mut(flow) else { return };
        let uid = e.uid();
        self.rec.bytes(now, uid, down, n, log);
        if let Some(fd) = e.fd
            && e.sent
            && now >= e.next_sample
        {
            e.sent = false;
            e.next_sample = now + SAMPLE_EVERY_MS;
            if let Some(r) = tcp_rtt(fd) {
                self.rec.rtt(now, uid, r, log);
            }
        }
        e.sent |= !down;
        match &mut e.owner {
            Owner::Known(_, app) => {
                let c = if down { &app.bytes_down } else { &app.bytes_up };
                c.fetch_add(n, Ordering::Relaxed);
            }
            Owner::Asking { down: d, up: u } => *(if down { d } else { u }) += n,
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
