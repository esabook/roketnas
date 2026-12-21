//! Roketnas's stage in tunnel-core's loop. M1: packets go straight through, in order,
//! in the same turn they arrive; the stage only applies control changes and publishes stats.
//! The scheduler (M5) replaces the pass-through with queues.

use crate::engine::{Shared, Snapshot};
use std::collections::VecDeque;
use std::sync::Arc;
use std::sync::atomic::Ordering;
use tunnel_core::Direction;
use tunnel_core::tunnel::{LoopStats, Network, Stage};

const STATS_EVERY_MS: u64 = 200;

pub(crate) struct PassThrough {
    shared: Arc<Shared>,
    ipv6_upstream: bool,
    outbound: VecDeque<Vec<u8>>,
    inbound: VecDeque<Vec<u8>>,
    packets: [u64; 2],
    bytes: [u64; 2],
    last_publish: u64,
}

impl PassThrough {
    pub(crate) fn new(shared: Arc<Shared>, ipv6_upstream: bool) -> Self {
        PassThrough {
            shared,
            ipv6_upstream,
            outbound: VecDeque::new(),
            inbound: VecDeque::new(),
            packets: [0; 2],
            bytes: [0; 2],
            last_publish: 0,
        }
    }

    fn publish(&self, running: bool, stats: &LoopStats) {
        let c = &self.shared.counters;
        let mut s = Snapshot {
            running,
            packets_in: self.packets[Direction::Inbound as usize],
            packets_out: self.packets[Direction::Outbound as usize],
            bytes_in: self.bytes[Direction::Inbound as usize],
            bytes_out: self.bytes[Direction::Outbound as usize],
            bytes_down: c.bytes_down.load(Ordering::Relaxed),
            bytes_up: c.bytes_up.load(Ordering::Relaxed),
            tcp_open: c.tcp_open.load(Ordering::Relaxed),
            udp_open: c.udp_open.load(Ordering::Relaxed),
            flows_total: c.flows_total.load(Ordering::Relaxed),
            tun_write_errors: stats.tun_write_errors,
            uid_known: c.uid_known.load(Ordering::Relaxed),
            uid_unknown: c.uid_unknown.load(Ordering::Relaxed),
            uid_unknown_udp: c.uid_unknown_udp.load(Ordering::Relaxed),
            uid_us_total: c.uid_us_total.load(Ordering::Relaxed),
            uid_us_max: c.uid_us_max.load(Ordering::Relaxed),
            flows_blocked: c.flows_blocked.load(Ordering::Relaxed),
            ..Snapshot::default()
        };
        let e = *crate::engine::lock(&c.estimate);
        (s.link, s.rate_down, s.rate_up, s.cap_down, s.cap_up) = (e.state, e.ewma_down, e.ewma_up, e.cap_down, e.cap_up);
        (s.conf_down, s.conf_up, s.queue_ms, s.base_rtt_ms) = (e.conf_down, e.conf_up, e.queue_ms, e.base_rtt_ms);
        s.target_down = c.target_down.load(Ordering::Relaxed);
        s.target_up = c.target_up.load(Ordering::Relaxed);
        s.udp_dropped = c.udp_dropped.load(Ordering::Relaxed);
        s.udp_dropped_up = c.udp_dropped_up.load(Ordering::Relaxed);
        s.quic_to_tcp = c.quic_to_tcp.load(Ordering::Relaxed);
        s.probe_rtt_ms = c.probe_rtt_ms.load(Ordering::Relaxed);
        s.probe_base_ms = c.probe_base_ms.load(Ordering::Relaxed);
        s.busy_ping_ms = match c.busy_ping_ms.load(Ordering::Relaxed) {
            0 | u64::MAX => -1,
            ms => ms as i64,
        };
        s.probe_queue_ms = match c.probe_queue_ms.load(Ordering::Relaxed) {
            u64::MAX => -1,
            ms => ms as i64,
        };
        *crate::engine::lock(&self.shared.snapshot) = s;
    }
}

impl Stage for PassThrough {
    fn start<N: Network>(&mut self, net: &mut N) {
        net.configure(self.ipv6_upstream, false);
    }

    fn control<N: Network>(&mut self, net: &mut N) -> bool {
        if !self.shared.dirty.swap(false, Ordering::AcqRel) {
            return true;
        }
        let c = std::mem::take(&mut *crate::engine::lock(&self.shared.control));
        if let Some(v6) = c.ipv6_upstream {
            self.ipv6_upstream = v6;
            net.configure(v6, false);
        }
        if c.cut_all {
            net.cut_all();
        }
        !c.stop
    }

    fn submit(&mut self, _now: u64, dir: Direction, packet: Vec<u8>) {
        self.packets[dir as usize] += 1;
        self.bytes[dir as usize] += packet.len() as u64;
        match dir {
            Direction::Outbound => self.outbound.push_back(packet),
            Direction::Inbound => self.inbound.push_back(packet),
        }
    }

    fn poll(&mut self, _now: u64, dir: Direction, mut sink: impl FnMut(Vec<u8>)) {
        let q = if dir == Direction::Outbound { &mut self.outbound } else { &mut self.inbound };
        for p in q.drain(..) {
            sink(p);
        }
    }

    fn next_deadline(&self) -> Option<u64> {
        None // nothing waits past the turn it arrived in
    }

    fn turn_done(&mut self, now: u64, stats: &LoopStats) {
        if now >= self.last_publish + STATS_EVERY_MS {
            self.publish(true, stats);
            self.last_publish = now;
        }
    }

    fn finished(&mut self, stats: &LoopStats) {
        self.publish(false, stats);
    }
}
