//! Roketnas's engine: [`tunnel_core`] with Roketnas's own stage
//! and flow hooks, and the interface Kotlin talks to.
//!
//! M1 (docs/PLAN.md): the tunnel carries everything untouched. The stage passes packets
//! straight through and the hooks only count flows and bytes; policy, the estimator and the
//! scheduler come in later steps, in the same two places.
//!
//! What crosses JNI is in [`engine::NpEngine`]: control and stats a few times a second, never
//! a packet. Kotlin hands over the TUN fd and the loop reads and writes it itself.

pub mod engine;
pub mod estimator;
pub mod scheduler;
pub mod field;
pub mod hooks;
pub mod logcat;
pub mod policy;
pub mod probe;
pub mod procnet;
pub mod stage;
#[cfg(target_os = "android")]
pub mod uid_jni;

uniffi::setup_scaffolding!();
