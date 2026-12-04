#!/usr/bin/env bash
# app/libs/*.aar is git-ignored; app/build.gradle.kts links app/libs/sherpa-onnx-2.0.3.aar.
# Local development and the unit-test job download the upstream prebuilt AAR under that
# name; the release APK build instead compiles the AAR from source (build-sherpa-aar.sh),
# as F-Droid does not accept prebuilt binaries.
set -euo pipefail
version=2.0.3
sha256=7744a3a8f08f017d59c2d8ed8d9b700345561f5abe9f4e06dc6eaef3a0b977b4
download=$(mktemp)
target="app/libs/sherpa-onnx-$version.aar"
mkdir -p app/libs
curl -fL --retry 5 --retry-all-errors -o "$download" \
  "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$version/sherpa-onnx-static-link-onnxruntime-$version.aar"
echo "$sha256  $download" | sha256sum -c -
mv "$download" "$target"
