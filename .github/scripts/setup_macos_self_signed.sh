#!/usr/bin/env bash
set -euo pipefail
# Never echo commands containing imported certificate secrets.
set +x

if [[ "${GITHUB_ACTIONS:-}" != "true" ]]; then
    echo "This script prepares an isolated GitHub Actions self-signed macOS signing keychain." >&2
    exit 1
fi
: "${RUNNER_TEMP:?RUNNER_TEMP is required}"
: "${GITHUB_ENV:?GITHUB_ENV is required}"

for secret_name in MACOS_SELF_SIGNED_CERT_P12_BASE64 MACOS_SELF_SIGNED_CERT_PASSWORD MACOS_SELF_SIGNED_IDENTITY; do
    if [[ -z "${!secret_name:-}" ]]; then
        echo "Missing required Actions secret: $secret_name" >&2
        exit 1
    fi
done

SIGNING_DIR="$RUNNER_TEMP/crossdesk-macos-signing"
KEYCHAIN_PATH="$SIGNING_DIR/signing.keychain-db"
CERT_P12="$SIGNING_DIR/self_signed.p12"

umask 077
mkdir "$SIGNING_DIR"
cleanup_setup() {
    local status=$?
    rm -f "$CERT_P12"
    if [[ "$status" -ne 0 ]]; then
        security delete-keychain "$KEYCHAIN_PATH" >/dev/null 2>&1 || true
        rm -rf "$SIGNING_DIR"
    fi
    exit "$status"
}
trap cleanup_setup EXIT

printf '%s' "$MACOS_SELF_SIGNED_CERT_P12_BASE64" | tr -d '[:space:]' | base64 --decode > "$CERT_P12"
KEYCHAIN_PASSWORD="$(openssl rand -hex 32)"
security create-keychain -p "$KEYCHAIN_PASSWORD" "$KEYCHAIN_PATH"
security set-keychain-settings -lut 21600 "$KEYCHAIN_PATH"
security unlock-keychain -p "$KEYCHAIN_PASSWORD" "$KEYCHAIN_PATH"

EXISTING_KEYCHAINS="$(security list-keychains -d user)"
KEYCHAIN_SEARCH_LIST=()
while IFS= read -r existing_keychain; do
    [[ -n "$existing_keychain" && "$existing_keychain" != "$KEYCHAIN_PATH" ]] || continue
    KEYCHAIN_SEARCH_LIST+=("$existing_keychain")
done <<< "$(printf '%s\n' "$EXISTING_KEYCHAINS" | sed -E 's/^[[:space:]]*"(.*)"[[:space:]]*$/\1/')"
security list-keychains -d user -s "$KEYCHAIN_PATH" \
    ${KEYCHAIN_SEARCH_LIST[@]+"${KEYCHAIN_SEARCH_LIST[@]}"}

security import "$CERT_P12" -P "$MACOS_SELF_SIGNED_CERT_PASSWORD" \
    -t cert -f pkcs12 -k "$KEYCHAIN_PATH" -T /usr/bin/codesign
security set-key-partition-list -S apple-tool:,apple:,codesign: -s \
    -k "$KEYCHAIN_PASSWORD" "$KEYCHAIN_PATH" >/dev/null

# Self-signed identities are not anchored to Apple roots on hosted runners, so
# query matching codesigning identities without -v and verify an exact match.
MATCHED_IDENTITY="$(security find-identity -p codesigning "$KEYCHAIN_PATH" | \
    awk -F '"' -v target="$MACOS_SELF_SIGNED_IDENTITY" '
        $2 == target {
            print $2
            count++
        }
        END { if (count != 1) exit 1 }')"
if [[ -z "$MATCHED_IDENTITY" ]]; then
    echo "Expected one matching self-signed code signing identity named '$MACOS_SELF_SIGNED_IDENTITY'." >&2
    exit 1
fi

{
    printf 'CROSSDESK_MACOS_KEYCHAIN=%s\n' "$KEYCHAIN_PATH"
    printf 'CROSSDESK_MACOS_SIGN_IDENTITY=%s\n' "$MATCHED_IDENTITY"
} >> "$GITHUB_ENV"

echo "Prepared persistent self-signed macOS code signing identity: $MATCHED_IDENTITY"
