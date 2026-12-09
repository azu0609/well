use std::{
    ffi::CStr,
    time::{SystemTime, UNIX_EPOCH},
};

pub fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |since| since.as_secs())
}

fn local(seconds: u64) -> libc::tm {
    unsafe {
        let mut tm = std::mem::zeroed();
        libc::localtime_r(&(seconds as libc::time_t), &mut tm);
        tm
    }
}

pub fn format(seconds: u64, pattern: &CStr) -> String {
    let mut buf = [0u8; 32];
    let length = unsafe { libc::strftime(buf.as_mut_ptr().cast(), buf.len(), pattern.as_ptr(), &local(seconds)) };
    String::from_utf8_lossy(&buf[..length]).into_owned()
}

pub fn stamp(seconds: u64) -> String {
    let (then, now) = (local(seconds), local(now()));
    let pattern = if (then.tm_year, then.tm_yday) == (now.tm_year, now.tm_yday) {
        c"%H:%M"
    } else if then.tm_year == now.tm_year {
        c"%b %-d %H:%M"
    } else {
        c"%b %-d %Y %H:%M"
    };
    format(seconds, pattern)
}
