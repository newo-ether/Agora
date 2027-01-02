#!/usr/bin/env bash
# Local bootstrap. CI and F-Droid invoke the source recipe directly.
set -euo pipefail
cd "$(dirname "$0")/.."
recipe=.github/build-sherpa-aar.sh
version=$(sed -n 's/^SHERPA_VERSION="\(.*\)"/\1/p' "$recipe")
target="app/libs/sherpa-onnx-$version.aar"
cache=.build-sherpa-aar
mkdir -p "$cache" app/libs
exec 9>"$cache/prepare.lock"
flock 9
key=$(sha256sum "$recipe" gradle/libs.versions.toml | sha256sum | cut -d' ' -f1)
stamp="$cache/local-$key.sha256"
if [[ -s "$target" && -f "$stamp" ]] && [[ $(sha256sum "$target") == "$(cat "$stamp")" ]]; then
  echo "Verified cached shared Sherpa $version"
  exit 0
fi
# Use a Linux filesystem even when the app checkout lives on a Windows drive.
stage=$(mktemp -d)
trap 'rm -rf -- "$stage"' EXIT
mkdir "$stage/.github" "$stage/.build-sherpa-aar"
cp "$recipe" "$stage/.github/"
for aar in "$cache"/onnxruntime-android-*.aar; do
  if [[ -f "$aar" ]]; then cp "$aar" "$stage/.build-sherpa-aar/"; fi
done
bash "$stage/$recipe"
cp "$stage/$target" "$target.new"
mv -f "$target.new" "$target"
sha256sum "$target" > "$stamp"
