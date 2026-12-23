//! `getConnectionOwnerUid` over plain JNI. UniFFI's callbacks go through JNA, whose reflection
//! costs about as much as the binder call itself, once per new flow, while the flow waits
//! (phone, 60 flows each, taken in turn: median 1.11 ms over JNA, 0.55 ms over JNI).
//! Kotlin's `UidBridge.install` hands over the object to call; [`take`] gives it to the next
//! engine started. Everything else stays on UniFFI.

use jni::objects::{GlobalRef, JClass, JMethodID, JObject, JValue};
use jni::signature::{Primitive, ReturnType};
use jni::{JNIEnv, JavaVM};
use std::net::IpAddr;
use std::sync::Mutex;
use tunnel_core::net::Flow;

pub struct Bridge {
    vm: JavaVM,
    target: GlobalRef,
    method: JMethodID,
}

static NEXT: Mutex<Option<Bridge>> = Mutex::new(None);

/// The bridge installed last, once.
pub fn take() -> Option<Bridge> {
    crate::engine::lock(&NEXT).take()
}

/// `UidBridge.install(target)`: whether it worked (if not, the engine asks over UniFFI).
#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_roketnas_vpn_UidBridge_install(mut env: JNIEnv, _: JClass, target: JObject) -> bool {
    let made = (|| {
        let class = env.get_object_class(&target)?;
        Ok(Bridge {
            method: env.get_method_id(class, "ownerUid", "(I[BI[BI)I")?,
            target: env.new_global_ref(&target)?,
            vm: env.get_java_vm()?,
        })
    })();
    let made: Option<Bridge> = made.map_err(|_: jni::errors::Error| env.exception_clear()).ok();
    let ok = made.is_some();
    *crate::engine::lock(&NEXT) = made;
    ok
}

impl Bridge {
    /// The uid, or -1 for any failure. Called on the `np-uid` thread, attached at its first call
    /// and detached when it ends.
    pub fn owner_uid(&self, f: &Flow) -> i32 {
        let ask = || -> jni::errors::Result<i32> {
            let mut env = self.vm.attach_current_thread_permanently()?;
            // The thread never returns to Java, so nothing else would free the arrays.
            let r = env.with_local_frame(4, |env| {
                let local = bytes(env, f.app.ip())?;
                let remote = bytes(env, f.remote.ip())?;
                let args = [
                    JValue::Int(f.proto.into()).as_jni(),
                    JValue::Object(&local).as_jni(),
                    JValue::Int(f.app.port().into()).as_jni(),
                    JValue::Object(&remote).as_jni(),
                    JValue::Int(f.remote.port().into()).as_jni(),
                ];
                // SAFETY: the method was looked up on this object's class with this signature.
                unsafe { env.call_method_unchecked(&self.target, self.method, ReturnType::Primitive(Primitive::Int), &args) }?.i()
            });
            if r.is_err() {
                let _ = env.exception_clear();
            }
            r
        };
        ask().unwrap_or(-1)
    }
}

fn bytes<'a>(env: &mut JNIEnv<'a>, ip: IpAddr) -> jni::errors::Result<JObject<'a>> {
    Ok(match ip {
        IpAddr::V4(a) => env.byte_array_from_slice(&a.octets()),
        IpAddr::V6(a) => env.byte_array_from_slice(&a.octets()),
    }?
    .into())
}
