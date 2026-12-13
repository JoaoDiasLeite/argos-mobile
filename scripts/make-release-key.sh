#!/bin/sh
# Creates the release signing key and stores it in the repository's secrets,
# from a shell with openssl and the GitHub CLI (signed in). Meant for the
# maintainer, once; works in the app's own Shell (System, Shell).
#
# The key is written to ./argos-release.p12, protected by the password you
# type. Keep that file and the password: without them no update can be
# installed over a released copy.
set -eu

REPO="${REPO:-JoaoDiasLeite/argos-mobile}"
OUT=argos-release.p12

if [ -e "$OUT" ]; then
    echo "$OUT already exists here. Move it away first; this script never overwrites a key." >&2
    exit 1
fi
gh auth status >/dev/null 2>&1 || { echo "Run 'gh auth login' first." >&2; exit 1; }

printf 'Password for the key (not shown): '
stty -echo; read -r PASS; stty echo; echo
printf 'Again: '
stty -echo; read -r AGAIN; stty echo; echo
[ "$PASS" = "$AGAIN" ] || { echo "The two do not match." >&2; exit 1; }
[ "${#PASS}" -ge 12 ] || { echo "Use at least 12 characters." >&2; exit 1; }

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
umask 077
openssl req -x509 -newkey rsa:4096 -sha256 -days 10000 -nodes \
    -keyout "$tmp/key.pem" -out "$tmp/cert.pem" -subj "/CN=Argos for Android" 2>/dev/null
PASS="$PASS" openssl pkcs12 -export -inkey "$tmp/key.pem" -in "$tmp/cert.pem" \
    -name argos -out "$OUT" -passout env:PASS

base64 "$OUT" | tr -d '\n' | gh secret set RELEASE_KEYSTORE_BASE64 -R "$REPO"
printf %s "$PASS" | gh secret set RELEASE_KEYSTORE_PASSWORD -R "$REPO"
printf %s "$PASS" | gh secret set RELEASE_KEY_PASSWORD -R "$REPO"
printf %s argos | gh secret set RELEASE_KEY_ALIAS -R "$REPO"

echo
echo "Done. Certificate fingerprint:"
openssl x509 -in "$tmp/cert.pem" -noout -fingerprint -sha256
echo "The key is in $(pwd)/$OUT. Back it up, with the password, outside this phone."
