//! Validate untrusted UTF-8 JSON before passing a bounded canonical document to Android.
use jni::{
    objects::{JByteArray, JObject},
    sys::jstring,
    JNIEnv,
};
use serde_json::Value;

fn check(v: &Value, depth: usize, left: &mut usize) -> bool {
    if depth > 16 || *left == 0 {
        return false;
    }
    *left -= 1;
    match v {
        Value::Object(m) => {
            m.len() <= 128
                && m.iter()
                    .all(|(k, x)| k.len() <= 128 && check(x, depth + 1, left))
        }
        Value::Array(a) => a.len() <= 512 && a.iter().all(|x| check(x, depth + 1, left)),
        Value::String(s) => s.len() <= 16384 && !s.contains('\0'),
        _ => true,
    }
}
fn canonical(b: &[u8]) -> Option<String> {
    if b.len() > 2 * 1024 * 1024 {
        return None;
    }
    let v: Value = serde_json::from_slice(b).ok()?;
    if !(v.is_object() || v.is_array()) || !check(&v, 0, &mut 24000) {
        return None;
    }
    serde_json::to_string(&v).ok()
}
#[no_mangle]
pub extern "system" fn Java_org_smartiscan_weather_Wire_canonical(
    env: JNIEnv,
    _: JObject,
    b: JByteArray,
) -> jstring {
    env.convert_byte_array(&b)
        .ok()
        .and_then(|bytes| canonical(&bytes))
        .and_then(|s| env.new_string(s).ok())
        .map_or(std::ptr::null_mut(), |s| s.into_raw())
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn accepts_weather() {
        assert!(canonical(br#"{"weather":[0,1,null]}"#).is_some());
    }
    #[test]
    fn bad_input() {
        for b in [&b"[NaN]"[..], b"{}{}", b"[\xff]", b"null"] {
            assert!(canonical(b).is_none());
        }
    }
    #[test]
    fn limits() {
        for s in [
            format!("[{}0]", "1,".repeat(512)),
            format!("{}{}", "[".repeat(18), "]".repeat(18)),
            format!("[\"{}\"]", "a".repeat(16385)),
            " ".repeat(2097153),
        ] {
            assert!(canonical(s.as_bytes()).is_none());
        }
    }
}
