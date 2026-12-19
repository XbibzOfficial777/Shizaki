# Rust audit — why Shizaki's native layer stays C++/BoringSSL

Date: 2026-12-19. Question: rebuild the heavy native parts in Rust for speed?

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
   300 KB–1 MB per ABI; Shizaki ships 4 ABIs. That would grow the 7.4 MB APK by
   ~15–50% to replace 135 KB of already-LTO'd C++.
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
