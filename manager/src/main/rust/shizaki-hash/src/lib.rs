//! Streaming SHA-256 for the downloaded update APK.
//!
//! This is Shizaki's one Rust component, and it exists for a narrow reason:
//! verifying an update used to load the whole APK into memory
//! (`File.readBytes()`) before hashing it. Here the file is read in 64 KiB
//! chunks, so peak memory is the buffer, not the APK, and the bulk-hashing
//! loop is memory-safe Rust. It is not claimed to make the app faster
//! overall; see `docs/RUST_AUDIT.md`.
//!
//! Failure contract: every failure — missing file, I/O error, bad path,
//! even a panic — comes back as `null`/`None`, and the Kotlin side falls
//! back to a streaming `MessageDigest`. Update verification must never
//! break because of this library.

use sha2::{Digest, Sha256};
use std::ffi::{c_char, c_void, CStr, CString};
use std::fs::File;
use std::io::{self, Read};
use std::path::Path;

/// Read chunk size: large enough that syscall overhead is negligible,
/// small enough to be irrelevant next to the APK it replaces in memory.
const CHUNK: usize = 64 * 1024;

/// SHA-256 of a file, streamed. Never holds more than one chunk.
pub fn sha256_file(path: &Path) -> io::Result<[u8; 32]> {
    let mut file = File::open(path)?;
    let mut hasher = Sha256::new();
    let mut buf = vec![0u8; CHUNK];
    loop {
        match file.read(&mut buf) {
            Ok(0) => break,
            Ok(n) => hasher.update(&buf[..n]),
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(e),
        }
    }
    Ok(hasher.finalize().into())
}

/// Lowercase hex digest, or `None` on any failure (the Kotlin fallback
/// signal).
pub fn sha256_hex_file(path: &Path) -> Option<String> {
    let digest = sha256_file(path).ok()?;
    let mut hex = String::with_capacity(64);
    for byte in digest {
        // Writing hex by hand keeps this dependency-free and panic-free:
        // both nibbles are masked to 0..=15 before indexing.
        const DIGITS: &[u8; 16] = b"0123456789abcdef";
        hex.push(DIGITS[(byte >> 4) as usize] as char);
        hex.push(DIGITS[(byte & 0x0f) as usize] as char);
    }
    Some(hex)
}

// ---------------------------------------------------------------------------
// JNI glue, hand-written for the three calls we need.
//
// The function-table layout below was verified against the NDK's jni.h
// (struct JNINativeInterface): NewStringUTF is entry 167,
// GetStringUTFChars 169 and ReleaseStringUTFChars 170, counting the four
// reserved slots. The padding array makes that offset explicit instead of
// hiding it in a magic index at each call site.
// ---------------------------------------------------------------------------

type JObject = *mut c_void;
type JString = *mut c_void;

/// The JVM hands native code a `JNIEnv*`, which points at a struct whose
/// first (only) field is the function table — so the entry point takes
/// `*mut *mut JniNativeInterface` and dereferences once to reach the
/// table, while the calls themselves receive the original `JNIEnv*`.
type JEnv = *mut *mut JniNativeInterface;

#[repr(C)]
pub struct JniNativeInterface {
    _reserved: [usize; 167],
    new_string_utf: unsafe extern "C" fn(JEnv, *const c_char) -> JString,
    _get_string_utf_length: usize,
    get_string_utf_chars: unsafe extern "C" fn(JEnv, JString, *mut u8) -> *const c_char,
    release_string_utf_chars: unsafe extern "C" fn(JEnv, JString, *const c_char),
}

/// `moe.shizuku.manager.utils.NativeHash.sha256File(String): String?`
///
/// Returns the lowercase hex digest, or null on any failure so Kotlin
/// falls back. No panic crosses this boundary: the body runs inside
/// `catch_unwind`, and the release profile keeps `panic = "unwind"` for
/// exactly that reason.
#[no_mangle]
pub extern "C" fn Java_moe_shizuku_manager_utils_NativeHash_sha256File(
    env: JEnv,
    _this: JObject,
    path: JString,
) -> JString {
    let result = std::panic::catch_unwind(|| sha256_file_jni(env, path));
    result.unwrap_or(std::ptr::null_mut())
}

fn sha256_file_jni(env: JEnv, path: JString) -> JString {
    if env.is_null() || path.is_null() {
        return std::ptr::null_mut();
    }
    // SAFETY: env is the JNIEnv the JVM handed us; *env is the function
    // table whose layout is verified above. Every pointer from the JVM is
    // null-checked before use, and the UTF chars are released on every
    // path that acquired them.
    unsafe {
        let table = *env;
        if table.is_null() {
            return std::ptr::null_mut();
        }
        let chars = ((*table).get_string_utf_chars)(env, path, std::ptr::null_mut());
        if chars.is_null() {
            return std::ptr::null_mut();
        }
        // Copy the path out, then release immediately: the digest work
        // must not hold a JVM string pinned. Modified UTF-8 that is not
        // plain UTF-8 (e.g. characters outside the BMP in a cache path)
        // yields None here and Kotlin's fallback handles the file.
        let owned_path = CStr::from_ptr(chars).to_str().ok().map(str::to_owned);
        ((*table).release_string_utf_chars)(env, path, chars);

        let Some(hex) = owned_path.and_then(|p| sha256_hex_file(Path::new(&p))) else {
            return std::ptr::null_mut();
        };
        match CString::new(hex) {
            Ok(c_hex) => ((*table).new_string_utf)(env, c_hex.as_ptr()),
            Err(_) => std::ptr::null_mut(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;

    fn temp_file(name: &str, contents: &[u8]) -> std::path::PathBuf {
        let path = std::env::temp_dir().join(format!(
            "shizaki-hash-test-{}-{name}",
            std::process::id()
        ));
        let mut file = File::create(&path).expect("create temp file");
        file.write_all(contents).expect("write temp file");
        path
    }

    // Known-answer vectors (FIPS 180-4 examples / sha256sum), not values
    // produced by this code.
    #[test]
    fn empty_file() {
        let path = temp_file("empty", b"");
        assert_eq!(
            sha256_hex_file(&path).as_deref(),
            Some("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855")
        );
        std::fs::remove_file(path).ok();
    }

    #[test]
    fn abc() {
        let path = temp_file("abc", b"abc");
        assert_eq!(
            sha256_hex_file(&path).as_deref(),
            Some("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        );
        std::fs::remove_file(path).ok();
    }

    #[test]
    fn large_multi_chunk_file() {
        // 200,003 bytes: crosses the 64 KiB chunk boundary three times and
        // ends mid-chunk. Expected value computed independently
        // (Python hashlib) for bytes i % 251.
        let contents: Vec<u8> = (0..200_003usize).map(|i| (i % 251) as u8).collect();
        let path = temp_file("large", &contents);
        assert_eq!(
            sha256_hex_file(&path).as_deref(),
            Some("49cbf04ab31e40bccff20650404805fc4a1f508e56d891f406ec592a2176d2e4")
        );
        std::fs::remove_file(path).ok();
    }

    #[test]
    fn nonexistent_file_is_none_not_a_panic() {
        let path = std::env::temp_dir().join("shizaki-hash-test-does-not-exist-xyz");
        assert!(sha256_file(&path).is_err());
        assert_eq!(sha256_hex_file(&path), None);
    }
}
