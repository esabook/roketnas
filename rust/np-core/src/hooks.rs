//! Network Priority's say in each flow ([`FlowHooks`]). For now every flow is allowed and read
//! as fast as the app takes it; the hooks count what goes through for the stats.
//!
//! The counters are atomics shared with [`crate::engine::NpEngine`], so Kotlin can read them
//! without waiting for the loop. They are touched once per socket read or write, not per packet.

use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use tunnel_core::Direction;
use tunnel_core::net::{Flow, FlowHooks, Verdict};
use tunnel_core::packet::PROTO_TCP;

/// What the hooks have seen since the tunnel started.
#[derive(Debug, Default)]
pub struct Counters {
    pub tcp_open: AtomicU64,
    pub udp_open: AtomicU64,
    pub flows_total: AtomicU64,
    /// Bytes read from servers (download) and written to them (upload), payload only.
    pub bytes_down: AtomicU64,
    pub bytes_up: AtomicU64,
}

impl Counters {
    fn open(&self, flow: &Flow) -> &AtomicU64 {
        if flow.proto == PROTO_TCP { &self.tcp_open } else { &self.udp_open }
    }
}

pub struct CountingHooks {
    counters: Arc<Counters>,
}

impl CountingHooks {
    pub fn new(counters: Arc<Counters>) -> Self {
        CountingHooks { counters }
    }
}

impl FlowHooks for CountingHooks {
    fn on_open(&mut self, flow: &Flow, _now: u64) -> Verdict {
        self.counters.open(flow).fetch_add(1, Ordering::Relaxed);
        self.counters.flows_total.fetch_add(1, Ordering::Relaxed);
        Verdict::Allow
    }

    fn on_bytes(&mut self, _flow: &Flow, dir: Direction, n: usize, _now: u64) {
        let c = if dir == Direction::Inbound { &self.counters.bytes_down } else { &self.counters.bytes_up };
        c.fetch_add(n as u64, Ordering::Relaxed);
    }

    fn on_close(&mut self, flow: &Flow) {
        self.counters.open(flow).fetch_sub(1, Ordering::Relaxed);
    }
}
