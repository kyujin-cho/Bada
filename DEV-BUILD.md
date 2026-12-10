# Bada Dev builds

The dev fork uses the existing Android Gradle wrapper. GitHub Actions is an
optional runner and update distribution channel. On a local machine with JDK
17, Android SDK and the project's Gradle dependencies, run:

```bash
bash scripts/build-dev.sh check
```

This is a compile check, not an update-channel APK. Do not distribute it as a
Bada Dev update.

For an installable dev update, use the same persistent PKCS12 signing key
(alias bada-dev) as the previous installed update and a higher dev build
number. Set BADA_DEV_KEYSTORE to its absolute local path,
BADA_DEV_KEYSTORE_PASSWORD securely in the environment, and
BADA_DEV_BUILD_NUMBER to a monotonically increasing integer; run:

```bash
bash scripts/build-dev.sh signed
```

The APK is in app/build/outputs/apk/github/debug/. Do not commit the key,
password, or a base64 representation. For automatic GitHub release publishing,
configure the repository Actions secrets BADA_DEV_KEYSTORE_B64 (base64 PKCS12
file) and BADA_DEV_KEYSTORE_PASSWORD. Keep a secure independent local backup.
If the previously installed dev APK was signed by a different key, Android
will not accept the new key as an in-place update. A one-time uninstall and
reinstall may be required; preserve app settings first.

When either secret is missing, CI reports an explicit release-blocked warning,
runs only the regular debug compile check and publishes no update artifact.
Once configured, normal code pushes build and publish signed dev prereleases.
The upstream main CI and v* stable release workflows are unchanged.
