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
STAMP_FILE="$ROOT_DIR/rustbridge/build/generated/source/uniffi/.build-stamp"
EXPECTED_KT="$BINDINGS_DIR/uniffi/aistudio_core/aistudio_core.kt"
VERSIONS_TOML="$ROOT_DIR/gradle/rust.versions.toml"
CRATE_TOML="$RUST_DIR/aistudio_core/Cargo.toml"
ANDROID_PLATFORM="28"

read_catalog_version() {
  local key="$1"
  sed -nE "s/^[[:space:]]*${key}[[:space:]]*=[[:space:]]*\"([^\"]+)\".*/\1/p" "$VERSIONS_TOML" | head -n 1
}

CARGO_NDK_VERSION="$(read_catalog_version cargoNdk)"
CATALOG_UNIFFI_VERSION="$(read_catalog_version uniffi)"
CARGO_UNIFFI_VERSION="$(sed -nE 's/^[[:space:]]*uniffi[[:space:]]*=[[:space:]]*\{[^}]*version[[:space:]]*=[[:space:]]*"=?([^"]+)".*/\1/p' "$CRATE_TOML" | head -n 1)"

if [[ -z "$CARGO_NDK_VERSION" || -z "$CATALOG_UNIFFI_VERSION" || -z "$CARGO_UNIFFI_VERSION" ]]; then
  echo "ERROR: Failed to read cargoNdk/uniffi versions from $VERSIONS_TOML or $CRATE_TOML." >&2
  exit 1
fi
if [[ "$CATALOG_UNIFFI_VERSION" != "$CARGO_UNIFFI_VERSION" ]]; then
  echo "ERROR: uniffi version mismatch: rust.versions.toml=${CATALOG_UNIFFI_VERSION}, Cargo.toml=${CARGO_UNIFFI_VERSION}." >&2
  exit 1
fi

file_sha256() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  else
    stat -c '%Y:%s' "$1" 2>/dev/null || stat -f '%m:%z' "$1"
  fi
}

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

# Ensure cargo-ndk is installed and matches the pinned version.
if ! cargo ndk --version >/dev/null 2>&1; then
  echo "Installing cargo-ndk ${CARGO_NDK_VERSION}..."
  cargo install cargo-ndk --version "$CARGO_NDK_VERSION" --locked
else
  INSTALLED_NDK_VER="$(cargo ndk --version 2>/dev/null || true)"
  if [[ "$INSTALLED_NDK_VER" != *"$CARGO_NDK_VERSION"* ]]; then
    if [[ "${STRICT_CARGO_NDK:-0}" == "1" ]]; then
      echo "ERROR: expected cargo-ndk ${CARGO_NDK_VERSION}, found '${INSTALLED_NDK_VER}' (STRICT_CARGO_NDK=1)." >&2
      exit 1
    fi
    echo "WARNING: expected cargo-ndk ${CARGO_NDK_VERSION}, found '${INSTALLED_NDK_VER}'." >&2
  fi
fi

mkdir -p "$ARM64_DIR" "$BINDINGS_DIR" "$(dirname "$STAMP_FILE")"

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

echo "Building aistudio_core (${PROFILE}) for arm64-v8a (API ${ANDROID_PLATFORM})..."
CARGO_LOCK_FLAG=()
if [[ -f "$RUST_DIR/Cargo.lock" ]]; then
  CARGO_LOCK_FLAG=(--locked)
fi
CARGO_ARGS=("${CARGO_LOCK_FLAG[@]}" -p aistudio_core --lib)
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

TARGET_DIR="${CARGO_TARGET_DIR:-${CARGO_BUILD_TARGET_DIR:-$RUST_DIR/target}}"
if [[ "$TARGET_DIR" != /* ]]; then
  TARGET_DIR="$RUST_DIR/$TARGET_DIR"
fi
UNSTRIPPED_SO="${TARGET_DIR}/aarch64-linux-android/${PROFILE}/libaistudio_core.so"
if [[ ! -f "$UNSTRIPPED_SO" ]]; then
  if [[ ! -f "$SO_PATH" ]]; then
    echo "ERROR: Expected shared library not found at $UNSTRIPPED_SO or $SO_PATH" >&2
    exit 1
  fi
  UNSTRIPPED_SO="$SO_PATH"
fi

UNSTRIPPED_SHA="$(file_sha256 "$UNSTRIPPED_SO")"
UNIFFI_TOML_SHA="$(file_sha256 "$RUST_DIR/aistudio_core/uniffi.toml")"
VERSIONS_TOML_SHA="$(file_sha256 "$VERSIONS_TOML")"
CURRENT_OUT_SHA=""
if [[ -f "$SO_PATH" ]]; then
  CURRENT_OUT_SHA="$(file_sha256 "$SO_PATH")"
fi
EXPECTED_STAMP="${PROFILE}|${UNSTRIPPED_SHA}|${UNIFFI_TOML_SHA}|${VERSIONS_TOML_SHA}|${CURRENT_OUT_SHA}"

if [[ -f "$STAMP_FILE" && -f "$SO_PATH" && -f "$EXPECTED_KT" ]] \
  && [[ "$(cat "$STAMP_FILE")" == "$EXPECTED_STAMP" ]] \
  && grep -q "class FfiCoreBridge" "$EXPECTED_KT"; then
  echo "Up-to-date: ${SO_PATH} and UniFFI bindings match current ${PROFILE} build."
else
  # Ensure jniLibs gets a fresh unstripped copy before stripping (guards against cargo-ndk
  # mtime freshness skips after in-place llvm-strip or switching debug <-> release).
  if [[ "$UNSTRIPPED_SO" != "$SO_PATH" && "$CURRENT_OUT_SHA" != "$UNSTRIPPED_SHA" ]]; then
    cp -f "$UNSTRIPPED_SO" "$SO_PATH"
  fi
  if [[ ! -f "$SO_PATH" ]]; then
    echo "ERROR: Expected shared library not found at $SO_PATH" >&2
    exit 1
  fi

  echo "Generating UniFFI Kotlin bindings from ${UNSTRIPPED_SO}..."
  (
    cd "$RUST_DIR"
    cargo run "${CARGO_LOCK_FLAG[@]}" -p aistudio_core --features bindgen-cli --bin uniffi-bindgen -- \
      generate "$UNSTRIPPED_SO" --language kotlin --no-format --crate aistudio_core \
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

  FINAL_OUT_SHA="$(file_sha256 "$SO_PATH")"
  printf '%s\n' "${PROFILE}|${UNSTRIPPED_SHA}|${UNIFFI_TOML_SHA}|${VERSIONS_TOML_SHA}|${FINAL_OUT_SHA}" > "$STAMP_FILE"
fi

echo "Built artifact:"
ls -lh "$SO_PATH"
echo "Generated bindings: $EXPECTED_KT"
