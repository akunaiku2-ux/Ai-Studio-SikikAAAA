#!/usr/bin/env bash
set -euo pipefail

PROFILE="${1:-}"
if [[ "$PROFILE" != "debug" && "$PROFILE" != "release" ]]; then
  echo "Usage: $0 <debug|release>" >&2
  exit 2
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
RUST_DIR="$ROOT_DIR/rust-core"
JNI_LIBS_DIR="$ROOT_DIR/rustbridge/src/main/jniLibs"
ARM64_DIR="$JNI_LIBS_DIR/arm64-v8a"
SO_PATH="$ARM64_DIR/libaistudio_core.so"
BINDINGS_DIR="$ROOT_DIR/rustbridge/build/generated/source/uniffi/main/kotlin"
EXPECTED_KT="$BINDINGS_DIR/uniffi/aistudio_core/aistudio_core.kt"
CARGO_NDK_VERSION="4.1.2"
ANDROID_PLATFORM="28"

# Resolve and validate ANDROID_NDK_HOME.
if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  if [[ -n "${ANDROID_NDK_LATEST_HOME:-}" && -d "${ANDROID_NDK_LATEST_HOME}" ]]; then
    export ANDROID_NDK_HOME="$ANDROID_NDK_LATEST_HOME"
  elif [[ -n "${ANDROID_HOME:-}" && -d "${ANDROID_HOME}/ndk" ]]; then
    LATEST_NDK="$(ls -1 "${ANDROID_HOME}/ndk" | sort -V | tail -n 1 || true)"
    if [[ -n "$LATEST_NDK" && -d "${ANDROID_HOME}/ndk/${LATEST_NDK}" ]]; then
      export ANDROID_NDK_HOME="${ANDROID_HOME}/ndk/${LATEST_NDK}"
    fi
  fi
fi

if [[ -z "${ANDROID_NDK_HOME:-}" || ! -d "${ANDROID_NDK_HOME}" ]]; then
  echo "ERROR: ANDROID_NDK_HOME is not set or does not point to an installed Android NDK." >&2
  exit 1
fi
echo "Using ANDROID_NDK_HOME=$ANDROID_NDK_HOME"

# Ensure aarch64-linux-android target is installed.
if ! rustup target list --installed | grep -qx "aarch64-linux-android"; then
  echo "Installing Rust target aarch64-linux-android..."
  rustup target add aarch64-linux-android
fi

# Ensure cargo-ndk is installed.
if ! cargo ndk --version >/dev/null 2>&1; then
  echo "Installing cargo-ndk ${CARGO_NDK_VERSION}..."
  cargo install cargo-ndk --version "$CARGO_NDK_VERSION" --locked
fi

mkdir -p "$ARM64_DIR" "$BINDINGS_DIR"

# Keep jniLibs strictly arm64-v8a only.
for abi_dir in "$JNI_LIBS_DIR"/*; do
  if [[ -d "$abi_dir" && "$(basename "$abi_dir")" != "arm64-v8a" ]]; then
    rm -rf "$abi_dir"
  fi
done

# Guarantee 16 KB ELF page alignment (Google Play API 35+ requirement) for target only.
TARGET_RUSTFLAGS="${CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS:-}"
if [[ "$TARGET_RUSTFLAGS" != *"max-page-size=16384"* ]]; then
  TARGET_RUSTFLAGS="${TARGET_RUSTFLAGS:+$TARGET_RUSTFLAGS }-C link-arg=-Wl,-z,max-page-size=16384"
fi

# Remove previous output so cargo-ndk's mtime freshness check never skips copying
# an unstripped binary (e.g. after llvm-strip or switching debug <-> release).
rm -f "$SO_PATH"

echo "Building aistudio_core (${PROFILE}) for arm64-v8a (API ${ANDROID_PLATFORM})..."
CARGO_ARGS=(-p aistudio_core --lib)
if [[ "$PROFILE" == "release" ]]; then
  CARGO_ARGS+=(--release)
  # Defer stripping until after uniffi-bindgen extracts ELF metadata.
  (
    cd "$RUST_DIR"
    CARGO_PROFILE_RELEASE_STRIP=none \
      CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="$TARGET_RUSTFLAGS" \
      cargo ndk -t arm64-v8a --platform "$ANDROID_PLATFORM" -o "$JNI_LIBS_DIR" build "${CARGO_ARGS[@]}"
  )
else
  (
    cd "$RUST_DIR"
    CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="$TARGET_RUSTFLAGS" \
      cargo ndk -t arm64-v8a --platform "$ANDROID_PLATFORM" -o "$JNI_LIBS_DIR" build "${CARGO_ARGS[@]}"
  )
fi

if [[ ! -f "$SO_PATH" ]]; then
  echo "ERROR: Expected shared library not found at $SO_PATH" >&2
  exit 1
fi

UNSTRIPPED_SO="${CARGO_TARGET_DIR:-$RUST_DIR/target}/aarch64-linux-android/${PROFILE}/libaistudio_core.so"
BINDGEN_SOURCE="$SO_PATH"
if [[ -f "$UNSTRIPPED_SO" ]]; then
  BINDGEN_SOURCE="$UNSTRIPPED_SO"
fi

echo "Generating UniFFI Kotlin bindings from ${BINDGEN_SOURCE}..."
(
  cd "$RUST_DIR"
  cargo run -p aistudio_core --features bindgen-cli --bin uniffi-bindgen -- \
    generate "$BINDGEN_SOURCE" --language kotlin --no-format --crate aistudio_core \
    --metadata-no-deps --out-dir "$BINDINGS_DIR"
)

if [[ ! -f "$EXPECTED_KT" ]]; then
  echo "ERROR: Expected Kotlin bindings not generated at $EXPECTED_KT" >&2
  exit 1
fi
if ! grep -q "class FfiCoreBridge" "$EXPECTED_KT"; then
  echo "ERROR: Generated Kotlin bindings appear empty or missing FfiCoreBridge." >&2
  exit 1
fi

if [[ "$PROFILE" == "release" ]]; then
  LLVM_STRIP="$(find "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" -maxdepth 3 -name llvm-strip \( -type f -o -type l \) | head -n 1 || true)"
  if [[ -z "$LLVM_STRIP" || ! -x "$LLVM_STRIP" ]]; then
    LLVM_STRIP="$(command -v llvm-strip || true)"
  fi
  if [[ -z "$LLVM_STRIP" || ! -x "$LLVM_STRIP" ]]; then
    echo "ERROR: llvm-strip not found inside $ANDROID_NDK_HOME" >&2
    exit 1
  fi
  echo "Stripping release library with $LLVM_STRIP..."
  "$LLVM_STRIP" --strip-unneeded "$SO_PATH"
fi

echo "Built artifact:"
ls -lh "$SO_PATH"
echo "Generated bindings: $EXPECTED_KT"
