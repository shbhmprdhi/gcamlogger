#!/usr/bin/env bash
set -euo pipefail
umask 077
for name in ANDROID_KEYSTORE_BASE64 ANDROID_KEYSTORE_PASSWORD ANDROID_KEY_ALIAS ANDROID_KEY_PASSWORD; do
  if [[ -z "${!name:-}" ]]; then
    echo "::error::Missing or empty GitHub Actions secret: $name"
    exit 1
  fi
  echo "$name is present"
done
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
if ! printf '%s' "$ANDROID_KEYSTORE_BASE64" | tr -d '[:space:]' | base64 --decode > "$tmp/release.jks"; then
  echo "::error::ANDROID_KEYSTORE_BASE64 is invalid Base64"
  exit 1
fi
if ! keytool -list -keystore "$tmp/release.jks" -storepass:env ANDROID_KEYSTORE_PASSWORD -alias "$ANDROID_KEY_ALIAS" > "$tmp/key-info" 2>&1; then
  echo "::error::Keystore, store password or key alias is invalid"
  exit 1
fi
fingerprint="$(keytool -exportcert -keystore "$tmp/release.jks" -storepass:env ANDROID_KEYSTORE_PASSWORD -alias "$ANDROID_KEY_ALIAS" 2>/dev/null | sha256sum | cut -d' ' -f1)"
expected=95f38755844a85b3fdf18e2ba1e16785a2868061de3cbe13932bc655156ecf09
if [[ "$fingerprint" != "$expected" ]]; then
  echo "::error::Signing certificate differs from the original GCamLogger key. Actual public SHA-256: $fingerprint"
  exit 1
fi
printf 'GCamLogger signing verification\n' > "$tmp/probe.txt"
jar --create --file "$tmp/probe.jar" -C "$tmp" probe.txt
if ! jarsigner -keystore "$tmp/release.jks" -storepass:env ANDROID_KEYSTORE_PASSWORD -keypass:env ANDROID_KEY_PASSWORD "$tmp/probe.jar" "$ANDROID_KEY_ALIAS" > "$tmp/sign.log" 2>&1; then
  echo "::error::Private key password is invalid or the alias cannot sign"
  exit 1
fi
if ! jarsigner -verify "$tmp/probe.jar" > "$tmp/verify.log" 2>&1 || ! grep -q 'jar verified' "$tmp/verify.log"; then
  echo "::error::Signing probe verification failed"
  exit 1
fi
echo "All four secrets verified: original certificate matches and private key signs successfully."
echo "Public certificate SHA-256: $fingerprint"
