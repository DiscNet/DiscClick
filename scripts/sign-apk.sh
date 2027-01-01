#!/usr/bin/env bash
set -euo pipefail

# Sign outside Gradle so no signing credentials enter its cache or build scans.
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK directory}"
tools="$ANDROID_HOME/build-tools/35.0.0"
unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
output="${1:-app/build/outputs/apk/release/DiscClick.apk}"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
if [[ -n "${DISCCLICK_KEYSTORE_BASE64:-}" ]]; then
    : "${DISCCLICK_PASSWORD:?Missing DISCCLICK_PASSWORD}"
    printf '%s' "$DISCCLICK_KEYSTORE_BASE64" | base64 -d > "$work/signing.p12"
else
    echo "Using a temporary signing key for this build."
    DISCCLICK_PASSWORD=$(openssl rand -hex 32)
    export DISCCLICK_PASSWORD
    keytool -genkeypair -storetype PKCS12 -alias discclick -keystore "$work/signing.p12" \
        -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=DiscClick" \
        -storepass:env DISCCLICK_PASSWORD -keypass:env DISCCLICK_PASSWORD
fi
"$tools/zipalign" -c -P 16 4 "$unsigned"
"$tools/apksigner" sign --ks "$work/signing.p12" --ks-key-alias discclick \
    --ks-pass env:DISCCLICK_PASSWORD --key-pass env:DISCCLICK_PASSWORD \
    --out "$output" "$unsigned"
"$tools/apksigner" verify --verbose --print-certs "$output"
sha256sum "$output" > "$output.sha256"
