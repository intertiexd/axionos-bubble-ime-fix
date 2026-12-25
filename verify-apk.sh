#!/usr/bin/env bash
# Usage: bash verify-apk.sh APK [build-tools directory]
set -euo pipefail
apk=$1
tools=${2:-$(dirname "$(command -v apksigner)")}
meta="$(dirname "$0")/release.properties"
version=$(sed -n 's/^version=v//p' "$meta")
code=$(sed -n 's/^versionCode=//p' "$meta")
pkg=io.github.intertiexd.axionbubbleimefix
expected=d6235bdac9f32516cca0eddfa79a6e36f4ff1171f12b31b8a76e3a4b03e99995
report=$("$tools/apksigner" verify --print-certs "$apk")
actual=$(printf '%s\n' "$report" | sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p')
[[ "$actual" == "$expected" ]] || { echo "Unexpected signing certificate" >&2; exit 1; }
badging=$("$tools/aapt2" dump badging "$apk")
[[ "$badging" == "package: name='$pkg' versionCode='$code' versionName='$version' "* ]] ||
    { echo "APK metadata mismatch" >&2; exit 1; }
[[ "$(unzip -p "$apk" assets/xposed_init)" == "$pkg.HookInit" ]]
[[ "$(unzip -Z1 "$apk" | grep -E '[.]dex$')" == classes.dex ]]
classes=$("$tools/dexdump" "$apk" | sed -n "s/.*Class descriptor  : '//p")
[[ "$classes" == *"/HookInit;"* && "$classes" != *"Lde/robv/android/xposed/"* ]]
