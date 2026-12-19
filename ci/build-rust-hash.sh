#!/usr/bin/env bash
# Build the Rust streaming SHA-256 library (libshizaki_hash.so) for every
# ABI the manager ships and place it in manager/src/main/jniLibs/<abi>/,
# where Gradle packages it like any other native library.
#
# The .so files are generated, never committed (see .gitignore). A local
# Gradle build without them still succeeds: NativeHash falls back to a
# streaming MessageDigest at runtime. CI runs this before Gradle so the
# shipped APKs carry the Rust implementation.
#
# Needs: an Android NDK (ANDROID_NDK_HOME / ANDROID_NDK_ROOT, or one under
# $ANDROID_HOME/ndk) and Rust (rustup is bootstrapped if missing).
set -euo pipefail

cd "$(dirname "$0")/.."
CRATE="manager/src/main/rust/shizaki-hash"
JNILIBS="manager/src/main/jniLibs"
API=24 # minSdk; the native library must load on the oldest supported phone

# --- Rust -------------------------------------------------------------------
if ! command -v cargo >/dev/null 2>&1; then
    if [ -x "$HOME/.cargo/bin/cargo" ]; then
        export PATH="$HOME/.cargo/bin:$PATH"
    else
        echo "Rust not found; installing via rustup (minimal profile)"
        curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs \
            | sh -s -- -y --no-modify-path --profile minimal --default-toolchain stable
        export PATH="$HOME/.cargo/bin:$PATH"
    fi
fi

# --- NDK --------------------------------------------------------------------
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK" ] && [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME/ndk" ]; then
    # Newest installed NDK wins.
    NDK="$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -n 1 || true)"
fi
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
    echo "::error::Android NDK not found (set ANDROID_NDK_HOME or ANDROID_HOME)" >&2
    exit 1
fi
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
echo "Using NDK: $NDK"

# Host tests first: known-answer SHA-256 vectors must pass before anything
# is cross-compiled into an APK.
cargo test --locked --manifest-path "$CRATE/Cargo.toml"

# --- Cross-compile one .so per shipped ABI ----------------------------------
# abi : rust target : NDK clang prefix
build_abi() {
    local abi="$1" target="$2" clang_prefix="$3"
    local clang="$TOOLCHAIN/${clang_prefix}${API}-clang"
    if [ ! -x "$clang" ]; then
        echo "::error::NDK clang not found: $clang" >&2
        exit 1
    fi
    rustup target add "$target" >/dev/null
    local upper
    upper="$(echo "$target" | tr 'a-z-' 'A-Z_')"
    # Link (and assemble, if a dependency needs cc) with the NDK clang for
    # exactly minSdk, and align 64-bit libraries for 16 KiB pages.
    export "CARGO_TARGET_${upper}_LINKER=$clang"
    export "CC_${target//-/_}=$clang"
    export "AR_${target//-/_}=$TOOLCHAIN/llvm-ar"
    case "$abi" in
        arm64-v8a|x86_64)
            export "CARGO_TARGET_${upper}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384"
            ;;
    esac
    cargo build --locked --release --manifest-path "$CRATE/Cargo.toml" --target "$target"
    mkdir -p "$JNILIBS/$abi"
    cp "$CRATE/target/$target/release/libshizaki_hash.so" "$JNILIBS/$abi/libshizaki_hash.so"
    echo "$abi: $(stat -c%s "$JNILIBS/$abi/libshizaki_hash.so") bytes -> $JNILIBS/$abi/libshizaki_hash.so"
}

build_abi arm64-v8a   aarch64-linux-android   aarch64-linux-android
build_abi armeabi-v7a armv7-linux-androideabi armv7a-linux-androideabi
build_abi x86_64      x86_64-linux-android    x86_64-linux-android
