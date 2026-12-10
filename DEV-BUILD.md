# Bada Dev builds

Pushes to `feature/local-share-forwarding` automatically build and publish a
versioned Bada Dev prerelease. The read-only build job compiles an unsigned APK
and verifies alignment. A separate publishing job downloads the artifact,
checks build metadata and SHA-256 checksums, signs it with the persistent dev
key, verifies the APK and compares the signing certificate to the previous
dev release before publishing. Gradle never receives the signing credentials.
Upstream main and stable workflows are unchanged.

## One-time setup

Use the **same** PKCS12 signing key that signed your installed Bada Dev
(alias `bada-dev`). The default local path is `~/.keys/bada-dev.p12`.

With authenticated GitHub CLI in Termux:

```sh
base64 -w0 "${BADA_DEV_KEYSTORE:-$HOME/.keys/bada-dev.p12}" |
  gh secret set BADA_DEV_KEYSTORE_B64 -R johnrigler/Bada
gh secret set BADA_DEV_KEYSTORE_PASSWORD -R johnrigler/Bada
gh secret list -R johnrigler/Bada
```

Enter the existing keystore password at the prompt. Never commit the key or
password or paste them in chat. Keep a secure backup of the key. This setup
trusts GitHub Actions and anyone authorized to modify its workflows with the
dev signing key; do not use this key for stable Bada or any other app.

After both secrets exist, rerun the latest dev workflow if necessary.
Future changes need no local signing or git pull. Open Bada Dev's
Check for updates screen and select Update. Android may ask for permission to
install updates from Bada Dev.

## Optional local workflow

The previous local build and signing scripts remain available:
`bash scripts/build-dev.sh check`, `unsigned`, or `signed`, and
`bash scripts/publish-dev.sh` for manual publication when CI signing is not
available. Do not publish a version equal to or older than an existing release.
