//! Which apps may use the network (M3): ALLOW unless blocked, and in strict mode flows whose
//! app is unknown are blocked too. Kotlin sets it ([`crate::engine::NpEngine::set_policy`])
//! from any thread; the hooks read it on the loop's thread and notice a change by its
//! generation, so a change applies to open flows as well, without restarting the VPN.

use std::collections::HashSet;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};
use tunnel_core::net::{Flow, Verdict};

use crate::hooks::UNKNOWN_UID;
use crate::scheduler::Tier;

/// Uids never blocked: the kernel and root (0), the system server (1000), the system DNS
/// resolver (1051). Without them a blocked list could cut the phone off.
pub const ALWAYS_ALLOWED: [i32; 3] = [0, 1000, 1051];

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Rules {
    pub blocked: HashSet<i32>,
    /// Block flows whose app is not known as well.
    pub strict: bool,
    /// Tiers for the scheduler (M5): every other app is Biasa.
    pub utama: HashSet<i32>,
    pub latar: HashSet<i32>,
    /// Latar apps get no QUIC (UDP 443), so they use TCP: see [`Rules::quic_to_tcp`].
    pub tcp_for_latar: bool,
}

impl Rules {
    /// Whether any flow could be blocked: only then do new flows wait for their app.
    pub fn active(&self) -> bool {
        self.strict || !self.blocked.is_empty()
    }

    /// Whether any app is Latar.
    pub fn has_latar(&self) -> bool {
        !self.latar.is_empty()
    }

    /// The system's own traffic is Utama, as is what the owner put there; Latar only if put
    /// there; everything else (an unknown app too) Biasa.
    pub fn tier(&self, uid: i32) -> Tier {
        if ALWAYS_ALLOWED.contains(&uid) || self.utama.contains(&uid) {
            Tier::Utama
        } else if self.latar.contains(&uid) {
            Tier::Latar
        } else {
            Tier::Biasa
        }
    }

    /// Whether a flow of an app at `tier` is QUIC that should go over TCP instead. A policer
    /// can only drop QUIC's datagrams, and QUIC backs off late and in steps; over TCP the
    /// scheduler sets the window and the pace. Browsers and video apps try TCP at once when
    /// UDP 443 is unreachable. Utama and Biasa keep QUIC.
    pub fn quic_to_tcp(&self, flow: &Flow, tier: Tier) -> bool {
        self.tcp_for_latar && tier == Tier::Latar && is_quic(flow)
    }

    pub fn verdict(&self, uid: i32) -> Verdict {
        if ALWAYS_ALLOWED.contains(&uid) {
            Verdict::Allow
        } else if self.blocked.contains(&uid) || (self.strict && uid == UNKNOWN_UID) {
            Verdict::Reject
        } else {
            Verdict::Allow
        }
    }
}

/// QUIC as far as ports tell: UDP to 443 (HTTP/3).
pub fn is_quic(flow: &Flow) -> bool {
    flow.proto == tunnel_core::packet::PROTO_UDP && flow.remote.port() == 443
}

/// Flows that are never held nor blocked, whoever owns them: DNS (the tunnel's resolver, or
/// any other on port 53), so names keep resolving for every app.
pub fn exempt(flow: &Flow) -> bool {
    flow.remote.port() == 53
}

/// The rules as Kotlin last set them.
#[derive(Debug, Default)]
pub struct Policy {
    rules: Mutex<Rules>,
    generation: AtomicU64,
}

impl Policy {
    pub fn set(&self, rules: Rules) {
        *crate::engine::lock(&self.rules) = rules;
        self.generation.fetch_add(1, Ordering::AcqRel);
    }

    pub fn generation(&self) -> u64 {
        self.generation.load(Ordering::Acquire)
    }

    pub fn rules(&self) -> Rules {
        crate::engine::lock(&self.rules).clone()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn blocked_and_strict() {
        let mut r = Rules::default();
        assert!(!r.active());
        assert_eq!(r.verdict(UNKNOWN_UID), Verdict::Allow, "fail-open");
        r.blocked.insert(10100);
        r.blocked.insert(1000); // the system cannot be blocked
        assert!(r.active());
        assert_eq!(r.verdict(10100), Verdict::Reject);
        assert_eq!(r.verdict(10200), Verdict::Allow);
        assert_eq!(r.verdict(1000), Verdict::Allow);
        r.strict = true;
        assert_eq!(r.verdict(UNKNOWN_UID), Verdict::Reject);
        assert_eq!(r.verdict(1051), Verdict::Allow);
    }

    #[test]
    fn tiers() {
        let mut r = Rules::default();
        r.utama.insert(10100);
        r.latar.insert(10200);
        r.latar.insert(1000);
        assert_eq!(r.tier(10100), Tier::Utama);
        assert_eq!(r.tier(10200), Tier::Latar);
        assert_eq!(r.tier(10300), Tier::Biasa);
        assert_eq!(r.tier(UNKNOWN_UID), Tier::Biasa);
        assert_eq!(r.tier(1000), Tier::Utama, "the system is never held back");
        assert!(!r.active(), "tiers alone hold no new flow");
    }
}
