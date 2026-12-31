#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-check}" in
  check)
    unset BADA_DEV_BUILD_NUMBER BADA_DEV_KEYSTORE BADA_DEV_KEYSTORE_PASSWORD BADA_DEV_UNSIGNED
    ;;
  unsigned)
    : "${BADA_DEV_BUILD_NUMBER:?Set a monotonically increasing dev build number}"
    unset BADA_DEV_KEYSTORE BADA_DEV_KEYSTORE_PASSWORD
    export BADA_DEV_UNSIGNED=1
    ;;
  signed)
    unset BADA_DEV_UNSIGNED
    : "${BADA_DEV_BUILD_NUMBER:?Set a monotonically increasing dev build number}"
    : "${BADA_DEV_KEYSTORE:?Set the absolute path to the persistent PKCS12 key}"
    : "${BADA_DEV_KEYSTORE_PASSWORD:?Set the key password in the environment}"
    test -r "$BADA_DEV_KEYSTORE"
    keytool -list -keystore "$BADA_DEV_KEYSTORE" -storetype PKCS12 -storepass:env BADA_DEV_KEYSTORE_PASSWORD -alias bada-dev >/dev/null
    ;;
  *) echo "Usage: $0 [check|unsigned|signed]" >&2; exit 2 ;;
esac
./gradlew :app:assembleGithubDebug --stacktrace
