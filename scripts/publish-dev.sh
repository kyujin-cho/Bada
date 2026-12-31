#!/usr/bin/env bash
# Run locally (including Termux). Never source this script.
set -euo pipefail
umask 077
repo=johnrigler/Bada
branch=feature/local-share-forwarding
key="${BADA_DEV_KEYSTORE:-$HOME/.keys/bada-dev.p12}"
test -r "$key" || { echo "Missing signing key: $key" >&2; exit 1; }
for cmd in gh apksigner sha256sum; do command -v "$cmd" >/dev/null; done
gh auth status
run="${1:-}"
if [ -z "$run" ]; then
  run=$(gh run list --repo "$repo" --branch "$branch" --workflow dev-apk.yml --status success --limit 1 --json databaseId --jq '.[0].databaseId // empty')
fi
[[ "$run" =~ ^[0-9]+$ ]] || { echo 'No successful build run found' >&2; exit 1; }
IFS=$'\t' read -r owner ref sha number result path <<< "$(gh api "repos/$repo/actions/runs/$run" --jq '[.head_repository.full_name,.head_branch,.head_sha,.run_number,.conclusion,.path]|@tsv')"
[[ "$owner" == "$repo" && "$ref" == "$branch" && "$sha" =~ ^[a-f0-9]{40}$ && "$number" =~ ^[0-9]+$ && "$result" == success && "$path" == .github/workflows/dev-apk.yml ]] || { echo 'Build provenance check failed' >&2; exit 1; }
(( number >= 1 && number <= 29999999 ))
version=$(printf 'dev-%010d' "$number")
tag="bada-$version"
latest=$(gh api --paginate "repos/$repo/releases?per_page=100" --jq '.[] | select(.draft == false and .prerelease == true and (.tag_name | test("^bada-dev-[0-9]{10}$"))) | .tag_name' | LC_ALL=C sort | tail -1)
if [[ -n "$latest" && ! "$tag" > "$latest" ]]; then
  echo "Refusing to publish $tag: existing dev release $latest is equal or newer" >&2
  exit 1
fi
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
gh run download "$run" --repo "$repo" --name Bada-Dev-unsigned --dir "$work"
cd "$work"
sha256sum -c SHA256SUMS
[[ "$(cat build.txt)" == "$(printf '%s\n%s' "$sha" "$number")" ]] || { echo 'Build metadata mismatch' >&2; exit 1; }
apk="Bada-Dev-$version.apk"
echo "Signing run $run, commit $sha, release $tag using $key"
apksigner sign --ks "$key" --ks-key-alias bada-dev --out "$apk" Bada-Dev-unsigned.apk
apksigner verify --verbose --print-certs "$apk"
sha256sum "$apk" > "$apk.sha256"
printf 'Publish %s to %s? [y/N] ' "$tag" "$repo"
read -r answer
[[ "$answer" == y || "$answer" == Y ]] || exit 1
gh release create "$tag" "$apk" "$apk.sha256" --repo "$repo" --target "$sha" --prerelease --latest=false --title "Bada Dev $version" --notes "Locally signed dev build $number, commit $sha, Actions run $run."
