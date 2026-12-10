# Bada Dev builds

GitHub Actions compiles a versioned, aligned, unsigned APK and uploads the
Bada-Dev-unsigned artifact with build metadata and SHA-256 checksums. It has
read-only repository permission and never receives a signing key or publishes
a release. Only the feature/local-share-forwarding branch is built by this
workflow. Upstream main and stable workflows are unchanged.

On a local machine with JDK 17 and Android SDK, use
`bash scripts/build-dev.sh check` for a compilation check or set
BADA_DEV_BUILD_NUMBER and run `bash scripts/build-dev.sh unsigned`.
For a fully local build and signing, use `bash scripts/build-dev.sh signed`
with BADA_DEV_BUILD_NUMBER, BADA_DEV_KEYSTORE, and BADA_DEV_KEYSTORE_PASSWORD.

On Termux, install apksigner, openjdk-21 and gh, then authenticate with
`gh auth login`. Keep the PKCS12 key (alias bada-dev) in
~/.keys/bada-dev.p12, or set BADA_DEV_KEYSTORE to an existing local key.
Never upload it or its password. Create it once with:

```sh
umask 077
mkdir -p ~/.keys
keytool -genkeypair -keystore ~/.keys/bada-dev.p12 -storetype PKCS12 \
  -alias bada-dev -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Bada Dev"
```

Back it up securely. If the installed app used a different signing key,
preserve settings and reinstall once. To publish from the checkout:

```sh
bash scripts/publish-dev.sh
```

An optional Actions run ID selects a specific successful run. Review the
commit, signing certificate and version before confirming publication.
The script checks build metadata and checksums against GitHub run identity;
this trusts GitHub's build infrastructure, not independent reproducibility.
It signs locally, verifies the signed APK, and publishes a versioned
prerelease with a checksum. No unsigned APK is published to Releases.
