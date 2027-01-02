#!/usr/bin/env bash
# build-sherpa-aar.sh - Build the sherpa-onnx Android AAR from source.
#
# F-Droid does not accept the prebuilt sherpa-onnx static-link AAR (it embeds
# a prebuilt static ONNX Runtime), so the release APK build compiles
# sherpa-onnx from a pinned commit here. The result links dynamically against
# libonnxruntime.so, which the app already ships via the Maven Central
# dependency com.microsoft.onnxruntime:onnxruntime-android (see
# gradle/libs.versions.toml); the official Maven AAR's headers/ and jni/
# directories provide everything needed to compile and link, so no
# onnxruntime sources are required.
#
# Inputs (environment):
#   ANDROID_NDK_HOME   NDK 28.2.13676358 (required; also exported as
#                      ANDROID_NDK for the sherpa build scripts)
#   ANDROID_HOME       Android SDK, used by the AAR gradle build
#   SHERPA_ONNX_SRC    Optional existing sherpa-onnx checkout at the pinned
#                      commit (the F-Droid recipe passes its srclibs checkout).
#                      When unset, the pinned commit is fetched from GitHub.
#
# Output: app/libs/sherpa-onnx-<version>.aar (app/libs is git-ignored;
# app/build.gradle.kts references this exact name).
set -euo pipefail

SHERPA_VERSION="2.0.3"
SHERPA_COMMIT="38016c6e0622e90bf417c35e8b47e0eb805af417"
ORT_VERSION="1.32.0" # keep in sync with gradle/libs.versions.toml
ORT_AAR_SHA256="8e8dbb412ed4939675a157702f0c1e3621b436a645af7f7244536ac20bfad628"
ABIS="arm64-v8a x86_64" # release ships arm64-v8a; x86_64 keeps the debug flavor working

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$ROOT"

NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK:-}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  echo "ERROR: set ANDROID_NDK_HOME to NDK 28.2.13676358" >&2
  exit 1
fi
export ANDROID_NDK="$NDK"
if [ -z "${ANDROID_HOME:-}" ]; then
  echo "ERROR: ANDROID_HOME is required for the AAR gradle build" >&2
  exit 1
fi

WORK="$ROOT/.build-sherpa-aar"
mkdir -p "$WORK"

# ── ONNX Runtime from Maven Central (headers + shared libs) ────────────────
ORT_AAR="$WORK/onnxruntime-android-$ORT_VERSION.aar"
if ! echo "$ORT_AAR_SHA256  $ORT_AAR" | sha256sum -c --status; then
  curl -fL --retry 5 --retry-all-errors -o "$ORT_AAR" \
    "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/$ORT_VERSION/onnxruntime-android-$ORT_VERSION.aar"
fi
echo "$ORT_AAR_SHA256  $ORT_AAR" | sha256sum -c -
unzip -o -q "$ORT_AAR" 'headers/*' 'jni/*' -d "$WORK/ort"

# ── sherpa-onnx source at the pinned commit ────────────────────────────────
if [ -n "${SHERPA_ONNX_SRC:-}" ]; then
  SRC="$(cd "$SHERPA_ONNX_SRC" && pwd)"
  head_commit="$(git -C "$SRC" rev-parse HEAD)"
  if [ "$head_commit" != "$SHERPA_COMMIT" ]; then
    echo "ERROR: SHERPA_ONNX_SRC is at $head_commit, expected $SHERPA_COMMIT" >&2
    exit 1
  fi
else
  SRC="$WORK/sherpa-onnx"
  if [ ! -d "$SRC/.git" ]; then
    git init -q "$SRC"
    git -C "$SRC" remote add origin https://github.com/k2-fsa/sherpa-onnx
  fi
  git -C "$SRC" fetch -q --depth 1 origin "$SHERPA_COMMIT"
  git -C "$SRC" checkout -q FETCH_HEAD
fi

# ── Build libsherpa-onnx-jni.so per ABI against the Maven ORT ──────────────
# kaldi/kaldifst asserts embed absolute __FILE__ paths in .rodata (they stay
# enabled in Release), so the .so bytes depend on the checkout location and
# GitHub CI and the F-Droid buildserver would produce different files. The NDK
# legacy toolchain overrides env CXXFLAGS, so inject -ffile-prefix-map into
# the sherpa build scripts' cmake invocation instead (the commit is pinned,
# the pattern is stable). --build-id=none drops the .note.gnu.build-id section:
# it hashes the pre-strip linker output, which is not byte-stable across
# build locations even when the final stripped .so is.
PMAP="-ffile-prefix-map=$SRC=sherpa-onnx"
for abi_script in build-android-arm64-v8a.sh build-android-x86-64.sh; do
  if ! grep -q 'ffile-prefix-map' "$SRC/$abi_script"; then
    sed -i "s|-DCMAKE_BUILD_TYPE=Release|-DCMAKE_BUILD_TYPE=Release -DCMAKE_C_FLAGS=$PMAP -DCMAKE_CXX_FLAGS=$PMAP -DCMAKE_SHARED_LINKER_FLAGS=-Wl,--build-id=none|" \
      "$SRC/$abi_script"
  fi
done
export SHERPA_ONNX_ENABLE_JNI=ON
export SHERPA_ONNX_ENABLE_C_API=OFF
export BUILD_SHARED_LIBS=ON
export SHERPA_ONNXRUNTIME_INCLUDE_DIR="$WORK/ort/headers"
JNILIBS="$SRC/android/SherpaOnnxAar/sherpa_onnx/src/main/jniLibs"
for abi in $ABIS; do
  case "$abi" in
    arm64-v8a) build_dir="build-android-arm64-v8a" ;;
    x86_64)    build_dir="build-android-x86-64" ;;
    *) echo "ERROR: unhandled ABI $abi" >&2; exit 1 ;;
  esac
  echo "=== sherpa-onnx $abi ==="
  export SHERPA_ONNXRUNTIME_LIB_DIR="$WORK/ort/jni/$abi"
  (cd "$SRC" && bash "./$build_dir.sh")
  mkdir -p "$JNILIBS/$abi"
  cp "$SRC/$build_dir/install/lib/libsherpa-onnx-jni.so" "$JNILIBS/$abi/"
done

# ── Assemble the AAR ───────────────────────────────────────────────────────
# Always use the project's pinned wrapper (gradle 8.6): system gradle on CI
# runners is far newer and incompatible with the SherpaOnnxAar AGP, and using
# the same gradle version everywhere keeps the AAR reproducible between
# GitHub CI and the F-Droid buildserver (both have network access).
AAR_PROJ="$SRC/android/SherpaOnnxAar"
chmod +x "$AAR_PROJ/gradlew"
(cd "$AAR_PROJ" && ./gradlew :sherpa_onnx:assembleRelease --no-daemon)

TARGET="app/libs/sherpa-onnx-$SHERPA_VERSION.aar"
mkdir -p app/libs
candidate="$AAR_PROJ/sherpa_onnx/build/outputs/aar/sherpa_onnx-release.aar"
for abi in $ABIS; do
  unzip -p "$candidate" "jni/$abi/libsherpa-onnx-jni.so" > "$WORK/check-$abi.so"
  readelf -d "$WORK/check-$abi.so" | grep -F '(NEEDED)' | grep -F '[libonnxruntime.so]'
done
if unzip -Z1 "$candidate" | grep -E '(^|/)libonnxruntime[^/]*[.]so$'; then
  echo "Sherpa must not bundle the Maven runtime" >&2
  exit 1
fi
cp "$candidate" "$TARGET.new"
mv -f "$TARGET.new" "$TARGET"
echo "=== built $TARGET ==="
sha256sum "$TARGET"
