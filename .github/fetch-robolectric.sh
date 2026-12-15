#!/usr/bin/env bash
# Robolectric 4.16 resolves its instrumented Android SDKs outside Gradle.
# Keep the manifest in sync with @Config SDKs (26, 28, 29, 34, 35) and compile SDK 36.
set -euo pipefail

artifact=org/robolectric/android-all-instrumented
repo="$HOME/.m2/repository/$artifact"
mirrors=(
  https://maven-central.storage-download.googleapis.com/maven2
  https://repo.maven.apache.org/maven2
)

verify() {
  printf '%s  %s\n' "$1" "$2" | sha512sum --check --status
}

download() {
  local path=$1 digest=$2 tmp=$3 mirror
  for mirror in "${mirrors[@]}"; do
    echo "Fetching $path from $mirror"
    if curl -fsSL --connect-timeout 15 --max-time 120 --retry 3 --retry-connrefused \
        --retry-max-time 150 -o "$tmp" "$mirror/$artifact/$path" && verify "$digest" "$tmp"; then
      return 0
    fi
    echo "Download or SHA-512 verification failed for $path on $mirror" >&2
  done
  return 1
}

# Fetch serially before Gradle starts its test workers. Only publish complete files.
while read -r digest path; do
  file="$repo/$path"
  if [[ ! -f "$file" ]] || ! verify "$digest" "$file"; then
    mkdir -p "$(dirname "$file")"
    tmp=$(mktemp "$file.XXXXXX")
    trap 'rm -f "$tmp"' EXIT
    download "$path" "$digest" "$tmp"
    mv -f "$tmp" "$file"
    trap - EXIT
  fi
  printf '%s' "$digest" > "$file.sha512"
done < "$(dirname "$0")/robolectric.sha512"
