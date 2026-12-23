//! Lines in logcat (tag `NpEngine`), for rare events only: a limit set or released. Never per
//! packet, flow or second. Nothing on the host.

#[cfg(target_os = "android")]
pub fn info(line: &str) {
    use std::ffi::{CString, c_char, c_int};
    #[link(name = "log")]
    unsafe extern "C" {
        fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    }
    const INFO: c_int = 4;
    let Ok(text) = CString::new(line) else { return };
    // SAFETY: both strings end in a NUL and outlive the call.
    unsafe {
        __android_log_write(INFO, c"NpEngine".as_ptr(), text.as_ptr());
    }
}

#[cfg(not(target_os = "android"))]
pub fn info(_line: &str) {}
