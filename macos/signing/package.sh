#!/bin/bash
# Run on a staging bundle only. Never generate an identity at build time.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
identity=${CUKTECH_SIGNING_DIR:-"$here/../../../mac-release-private"}
sign=${SIGN:-rcodesign}
app=${1:?Supply the staged Cuktech.app}
out=${2:?Supply the destination ZIP path}
[[ $(basename "$app") == Cuktech.app && -d "$app" && ! -e "$out" ]]
for file in encrypted.key password; do
  if [[ ! -s "$identity/$file" ]]; then
    echo "Missing release identity. Restore the original signing credentials." >&2
    exit 1
  fi
done
openssl x509 -in "$here/release.crt" -checkend 0 -noout
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
openssl x509 -in "$here/release.crt" -pubkey -noout > "$tmp/public"
key() { openssl pkey -in "$identity/encrypted.key" -passin "file:$identity/password" "$@"; }
key -pubout | cmp - "$tmp/public"
chmod 755 "$app/Contents/MacOS/Cuktech"
key | "$sign" sign --pem-file "$here/release.crt" --pem-file /dev/stdin \
  --timestamp-url none -e "$here/../Cuktech.entitlements" "$app"
"$sign" verify "$app/Contents/MacOS/Cuktech"
if [[ $(uname) == Darwin ]]; then codesign --verify --strict "$app"; fi
chmod -R a+rX "$app"
(cd "$(dirname "$app")" && zip -qry "$tmp/release.zip" Cuktech.app)
python3 "$here/verify.py" "$tmp/release.zip"
mv "$tmp/release.zip" "$out"
