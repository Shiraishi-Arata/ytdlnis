# Android 6 / API 23 shim

Python 3.14 and the bundled FFmpeg/aria2 libraries call `pwritev` (and a few
other newer libc entry points). Android 6's bionic does not export `pwritev`,
so the process fails to load with:

    CANNOT LINK EXECUTABLE: cannot locate symbol "pwritev"

`shim.c` provides those entry points and is built for arm64 against the
`android-23` NDK platform. The patch script adds `libpwritev_compat.so` to the
APK and makes six libraries load it:

    libaria2c.so
    libgdbm_python.so
    libpy_grp.so
    libpy__remote_debugging.so
    libpy__socket.so
    libpython3.14.so

It also clears the symbol version on `pwritev` in those libraries so the shim
can resolve it. The shim is only needed on API 23; newer Android exports the
symbols natively. The APK is re-signed after patching, so the release signing
key must be supplied.

## Build the shim

    ./tools/shim/build_shim.sh [output-dir]

Default output: `build/shim/libpwritev_compat.so`. Set `NDK` or
`ANDROID_NDK_HOME` if the NDK is not in the default location.

## Patch an APK

    ./tools/shim/patch_apk.sh input.apk output.apk \
        build/shim/libpwritev_compat.so \
        keystore.jks storePassword keyAlias keyPassword

The script requires `patchelf`, `zip`, and the Android build-tools
`zipalign`/`apksigner` (default `/opt/android-sdk/build-tools/36.0.0`, override
with `ANDROID_BUILD_TOOLS`). It patches arm64 libraries only; use the arm64 or
universal APK.

## Gradle task

    ./gradlew assembleGithubRelease patchAndroid6Apks

`patchAndroid6Apks` depends on the release assembly, builds the shim if needed,
and writes patched, re-signed copies to:

    dist/YTDLnis-<version>-arm64-v8a-release-github-android6-player.apk
    dist/YTDLnis-<version>-universal-release-github-android6-player.apk

It re-signs with the same debug signing config used by the GitHub release
build. For a different key, run `patch_apk.sh` directly with that keystore.