# Rust audit — C++/BoringSSL stays, plus one Rust component where it earns its place

Date: 2026-12-19. Question: rebuild the heavy native parts in Rust for speed?

Short answer: the existing native layer stays C++/BoringSSL (below), and Rust
is now used for exactly one job the audit itself named as the trigger —
bulk file hashing. See "Update: the hybrid state" at the end.

## What is actually native

| Component | Source | arm64 size in APK | Hot path |
|---|---|---|---|
| `libadb.so` | `adb_pairing.cpp` (230 lines) + `misc.cpp` | ~90 KB | SPAKE2 + HKDF + AES-GCM via **BoringSSL**, once per wireless pairing |
| `libshizuku.so` | `starter.cpp` (613) + selinux/cgroup/misc | ~25 KB | Process starter: fork/exec, SELinux context, cgroup — syscall-bound, runs once per start |
| `librish.so` | shell module | ~19 KB | Shell bridge, I/O-bound |

Total native code: ~1,400 lines, ~135 KB per ABI. Everything else is Kotlin/Compose
(UI) and Binder/ADB protocol code, which is Android-framework-bound by design.

## Why Rust would not make it faster

1. **The only compute-heavy work is already hardware crypto.** SPAKE2/AES-GCM run in
   BoringSSL with ARMv8 crypto extensions. A Rust rewrite would either call the same
   BoringSSL through FFI (identical speed, extra layer) or use pure-Rust crypto
   (slower, and a new audit surface for a pairing protocol).
2. **The starter is syscall-bound**, not CPU-bound. Rust cannot make fork/exec or
   SELinux transitions faster.
3. **Size cost is real, gain is not.** A Rust `cdylib` with std adds roughly
   300 KB per ABI (measured below); Shizaki ships 3 ABIs
   (arm64-v8a, armeabi-v7a, x86_64). Replacing 135 KB of already-LTO'd C++
   with that buys nothing.
4. **Risk**: `libshizuku.so` is executed directly from `nativeLibraryDir` as the
   privileged starter. Rewriting it risks breaking root/ADB start on devices we
   cannot test here, for zero measured benefit.

## What was done instead

- Native release flags: `-Os` → `-O2` (size cost is negligible at 135 KB, crypto and
  starter loops get the faster codegen), plus `-fno-semantic-interposition` and
  linker `--icf=all` on top of existing LTO/`--gc-sections`/strip.
- UI performance work (the part users actually feel) lives in the liquid-glass layer:
  no realtime backdrop blur, graphicsLayer-only bubble drag. See `LIQUID_GLASS.md`.

Revisit Rust only if a genuinely CPU-heavy, self-contained component appears
(e.g. bulk file hashing/compression in the file service) — then a small Rust
`cdylib` behind JNI for that one job makes sense.

## Update: the hybrid state (2026-12-19)

That component existed already, in Kotlin: verifying a downloaded update APK
did `File.readBytes()`, loading the whole APK into memory before hashing it
with `MessageDigest`. That one path is now Rust:

- **Crate**: `manager/src/main/rust/shizaki-hash`, a `cdylib` exporting one
  JNI function (`NativeHash.sha256File`). It streams the file in 64 KiB
  chunks through RustCrypto's `sha2` crate (the one dependency; the JNI glue
  is hand-written). Release profile: `opt-level = 3`, fat LTO, stripped,
  and deliberately `panic = "unwind"` so the entry point can catch a panic
  and return null instead of crashing the update check.
- **Benefit, honestly stated**: peak memory for update verification drops
  from the whole APK (~7 MB and growing) to one 64 KiB buffer, and the
  bulk-hashing loop is memory-safe. This does **not** make the app faster
  overall — hashing happens once per update download, and `MessageDigest`
  was already hardware-backed. Anyone claiming a general speedup from this
  is overselling it.
- **Size cost, measured** (stripped, NDK 29, API 24): arm64-v8a 319,184 B,
  armeabi-v7a 223,760 B, x86_64 350,544 B. Per-ABI split APKs grow by their
  one library; the universal APK grows by ~0.89 MB. `opt-level = "s"` was
  measured too and saved only ~2 KB (std dominates), so speed codegen stays.
- **Fallback is the safety property**: `NativeHash` loads the library with
  `runCatching`, validates the returned digest's shape, and on any failure —
  library absent (local build without Rust), wrong ABI, I/O error, malformed
  answer — falls back to a streaming Kotlin `MessageDigest`. The digest
  comparison itself is constant-time (`MessageDigest.isEqual`). Update
  verification cannot break because of Rust; worst case it is the old code
  with streaming added.
- **Build**: `ci/build-rust-hash.sh` runs the crate's known-answer tests,
  cross-compiles all three ABIs with the NDK clang at minSdk (API 24, 16 KiB
  page alignment on 64-bit), and drops the `.so` files into
  `manager/src/main/jniLibs/<abi>/` (gitignored, never committed). Every
  workflow that builds an APK (ci, release, app, pr-build) runs it before
  Gradle. A local Gradle build without it still succeeds via the fallback.

The starter and ADB pairing remain C++/BoringSSL for the reasons above. Rust
earned one job here; it does not get the others by momentum.
