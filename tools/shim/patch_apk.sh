#!/usr/bin/env bash
# Patches an arm64 Android 6 (API 23) release APK with libpwritev_compat.so.
# The bundled Python/ffmpeg libraries call pwritev/preadv, which Android 6's
# bionic does not export. Six libraries get the shim as a NEEDED entry and the
# pwritev symbol version is cleared so the shim can resolve it.
set -euo pipefail

if [ "$#" -lt 2 ]; then
    echo "usage: $0 <input.apk> <output.apk> [shim.so] [keystore] [storePassword] [keyAlias] [keyPassword]" >&2
    exit 2
fi

IN="$1"
OUT="$2"
SHIM="${3:-$(dirname "${BASH_SOURCE[0]}")/libpwritev_compat.so}"
KEYSTORE="${4:-$HOME/.android/debug.keystore}"
STORE_PASS="${5:-android}"
KEY_ALIAS="${6:-androiddebugkey}"
KEY_PASS="${7:-android}"

BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-/opt/android-sdk/build-tools/36.0.0}"
PATCHELF="${PATCHELF:-patchelf}"
ZIP="${ZIP:-zip}"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"

LIBS=(
    libaria2c.so
    libgdbm_python.so
    libpy_grp.so
    libpy__remote_debugging.so
    libpy__socket.so
    libpython3.14.so
)

if [ ! -f "$IN" ]; then echo "input APK not found: $IN" >&2; exit 1; fi
if [ ! -f "$SHIM" ]; then
    echo "shim not found: $SHIM (run tools/shim/build_shim.sh first)" >&2
    exit 1
fi
if [ ! -f "$KEYSTORE" ]; then echo "keystore not found: $KEYSTORE" >&2; exit 1; fi
for tool in "$PATCHELF" "$ZIP" "$ZIPALIGN" "$APKSIGNER"; do
    if [ ! -x "$tool" ] && ! command -v "$tool" >/dev/null 2>&1; then
        echo "missing tool: $tool" >&2
        exit 1
    fi
done

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
unzip -q "$IN" -d "$WORK"

mkdir -p "$(dirname "$OUT")"
for lib in "${LIBS[@]}"; do
    path="$WORK/lib/arm64-v8a/$lib"
    if [ ! -f "$path" ]; then
        echo "missing arm64 library in APK: $lib" >&2
        exit 1
    fi
    "$PATCHELF" --add-needed libpwritev_compat.so "$path"
    "$PATCHELF" --clear-symbol-version pwritev "$path"
    if ! "$PATCHELF" --print-needed "$path" | grep -qx 'libpwritev_compat.so'; then
        echo "failed to add shim dependency to $lib" >&2
        exit 1
    fi
    echo "patched $lib"
done

cp "$SHIM" "$WORK/lib/arm64-v8a/libpwritev_compat.so"

# Drop the old signature before re-signing; zipalign and apksigner add a fresh one.
find "$WORK/META-INF" -maxdepth 1 -type f \
    \( -name '*.SF' -o -name '*.RSA' -o -name '*.DSA' -o -name '*.EC' \) -delete 2>/dev/null || true

(
    cd "$WORK"
    "$ZIP" -q -r "$OUT" .
)

"$ZIPALIGN" -p -f 4 "$OUT" "$OUT.aligned"
mv "$OUT.aligned" "$OUT"
"$APKSIGNER" sign \
    --ks "$KEYSTORE" \
    --ks-pass "pass:$STORE_PASS" \
    --key-pass "pass:$KEY_PASS" \
    --ks-key-alias "$KEY_ALIAS" \
    --out "$OUT.signed" "$OUT"
mv "$OUT.signed" "$OUT"
"$APKSIGNER" verify "$OUT"
"$ZIPALIGN" -c -p 4 "$OUT"

echo "wrote $OUT"