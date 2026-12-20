//! Which apps may use the network (M3): ALLOW unless blocked, and in strict mode flows whose
//! app is unknown are blocked too. Kotlin sets it ([`crate::engine::NpEngine::set_policy`])
//! from any thread; the hooks read it on the loop's thread and notice a change by its
//! generation, so a change applies to open flows as well, without restarting the VPN.

use std::collections::HashSet;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};
use tunnel_core::net::{Flow, Verdict};

use crate::hooks::UNKNOWN_UID;

/// Uids never blocked: the kernel and root (0), the system server (1000), the system DNS
/// resolver (1051). Without them a blocked list could cut the phone off.
pub const ALWAYS_ALLOWED: [i32; 3] = [0, 1000, 1051];

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Rules {
    pub blocked: HashSet<i32>,
    /// Block flows whose app is not known as well.
    pub strict: bool,
}

impl Rules {
    /// Whether any flow could be blocked: only then do new flows wait for their app.
    pub fn active(&self) -> bool {
        self.strict || !self.blocked.is_empty()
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
}
