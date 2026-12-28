#!/usr/bin/env bash
# Builds libpwritev_compat.so for arm64 Android >= 6 (API 23).
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
OUT_DIR="${1:-$ROOT_DIR/build/shim}"
NDK_ROOT="${NDK:-${ANDROID_NDK_HOME:-/opt/android-sdk/ndk/26.3.11579264}}"
HOST_DIR="$(find "$NDK_ROOT/toolchains/llvm/prebuilt" -mindepth 1 -maxdepth 1 -type d | head -n1)"
CC="$HOST_DIR/bin/aarch64-linux-android23-clang"

if [ ! -x "$CC" ]; then
    echo "NDK clang not found: $CC" >&2
    exit 1
fi

mkdir -p "$OUT_DIR"
"$CC" -shared -fPIC -O2 -Wall -o "$OUT_DIR/libpwritev_compat.so" \
    "$(dirname "${BASH_SOURCE[0]}")/shim.c" \
    -Wl,--version-script="$(dirname "${BASH_SOURCE[0]}")/shim.map" \
    -Wl,-soname,libpwritev_compat.so

echo "built $OUT_DIR/libpwritev_compat.so"