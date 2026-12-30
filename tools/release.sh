#!/usr/bin/env bash
# Builds, signs and publishes a release from this computer: tests, signed APK, tag, GitHub release with the APK.
#   tools/release.sh 1.2           everything; asks once before anything leaves this computer
#   tools/release.sh --check 1.2   only the checks at the start
# Before: raise versionCode and versionName, add changelogs/<versionCode>.txt (en-US, de-DE), commit.
# Needs, both outside the repository:
#   $KEYSTORE    signing key (default ~/keys/ibd-tools.jks); apksigner asks for the password
#   $TOKEN_FILE  fine-grained GitHub token, only this repository, "Contents: Read and write", chmod 600
set -euo pipefail
cd "$(dirname "$0")/.."

SLUG=ibd-tools/ibd-health
OWNER=ibd-tools
KEYSTORE="${KEYSTORE:-$HOME/keys/ibd-tools.jks}"
TOKEN_FILE="${TOKEN_FILE:-$HOME/.config/ibd-health/github-token}"
GRADLE="${GRADLE:-./gradlew}"
BUILD_TOOLS="${BUILD_TOOLS:-$HOME/Android/Sdk/build-tools/35.0.0}"
# Not newer: signatures made with 35 or later cannot be copied to a rebuilt APK (https://f-droid.org/en/docs/Reproducible_Builds/)
SIGN_TOOLS="${SIGN_TOOLS:-$HOME/Android/Sdk/build-tools/34.0.0}"
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/temurin-17-jdk-amd64}"
API="https://api.github.com/repos/$SLUG"

die() { echo "ERROR: $*" >&2; exit 1; }
step() { echo; echo "== $*"; }
# The token goes in through stdin, so that it never shows up in the process list
api() { printf 'header = "Authorization: Bearer %s"\n' "$TOKEN" | curl -sS --fail-with-body -K - -H "Accept: application/vnd.github+json" "$@"; }
json() { python3 -c "import json,sys; d=json.load(sys.stdin); print($1)"; }

CHECK_ONLY=no
if [ "${1:-}" = --check ]; then CHECK_ONLY=yes; shift; fi
V="${1:-}"
[[ "$V" =~ ^[0-9]+(\.[0-9]+)+$ ]] || die "Usage: tools/release.sh [--check] VERSION"
TAG="v$V"

step "Checking repository"
[ "$(git config --get remote.origin.url)" = "git@github-anon:$SLUG.git" ] || die "origin is not git@github-anon:$SLUG.git"
MAIL="$(git config user.email)"
[ "$(git config user.name)" = "$OWNER" ] && [[ "$MAIL" == *"+$OWNER@users.noreply.github.com" ]] || die "Git identity is not $OWNER with the noreply address"
[ "$(git branch --show-current)" = main ] || die "Not on main"
git diff --quiet HEAD -- || die "There are uncommitted changes"
NEW="$(git ls-files --others --exclude-standard -- app fastlane tools docs gradle .github)"
[ -z "$NEW" ] || die "Files that are not committed: $NEW"

GRADLE_FILE=app/build.gradle.kts
CODE="$(sed -nE 's/^ *versionCode *= *([0-9]+).*/\1/p' "$GRADLE_FILE")"
NAME="$(sed -nE 's/^ *versionName *= *"([^"]+)".*/\1/p' "$GRADLE_FILE")"
[ "$NAME" = "$V" ] || die "versionName is $NAME, not $V"
for l in en-US de-DE; do
    f="fastlane/metadata/android/$l/changelogs/$CODE.txt"
    [ -s "$f" ] || die "$f is missing"
    python3 -c 'import sys; sys.exit(len(open(sys.argv[1], encoding="utf-8").read()) > 500)' "$f" || die "$f is longer than 500 characters"
done

# The release text: the section of this version in CHANGELOG.md
section() { awk -v h="## [$V] " 'index($0, h) == 1 { on = 1; sub(/^## /, "### "); gsub(/[][]/, ""); print; next } on && (/^## / || /^\[[0-9.]+\]: /) { exit } on' CHANGELOG.md; }
[ "$(section | wc -l)" -gt 2 ] || die "CHANGELOG.md has no section \"## [$V] — date\""

git fetch --quiet --tags origin main
git merge-base --is-ancestor FETCH_HEAD HEAD || die "main on GitHub has commits that are missing here"
# A tag on this very commit is left over from a run that stopped after the push; whether a release exists is checked below
REMOTE_TAG="$(git ls-remote origin "refs/tags/$TAG^{}" | cut -f1)"
[ -z "$REMOTE_TAG" ] || [ "$REMOTE_TAG" = "$(git rev-parse HEAD)" ] || die "$TAG is already on GitHub for another commit"
if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
    [ "$(git rev-parse "$TAG^{commit}")" = "$(git rev-parse HEAD)" ] || die "$TAG exists here on another commit"
fi
LAST="$(git tag --list 'v*' --sort=-v:refname | grep -vx "$TAG" | head -1 || true)"
if [ -n "$LAST" ]; then
    OLD="$(git show "$LAST:$GRADLE_FILE" | sed -nE 's/^ *versionCode *= *([0-9]+).*/\1/p')"
    [ "$CODE" -gt "$OLD" ] || die "versionCode $CODE is not higher than $OLD in $LAST"
fi
# What a push would make public for good: identity, time zone, attribution
while IFS='|' read -r h an ae cn ce ad cd; do
    [ "$an|$ae|$cn|$ce" = "$OWNER|$MAIL|$OWNER|$MAIL" ] || die "Commit $h has another author or committer"
    [[ "$ad" == *+00:00 && "$cd" == *+00:00 ]] || [[ "$ad" == *Z && "$cd" == *Z ]] || die "Commit $h is not in UTC"
done < <(git log --format='%h|%an|%ae|%cn|%ce|%aI|%cI' FETCH_HEAD..HEAD)
if git log --format=%B FETCH_HEAD..HEAD | grep -qiE '^Co-Authored-By:|Generated with'; then die "A commit message has an attribution line"; fi

step "Checking key and token"
[ -x "$SIGN_TOOLS/apksigner" ] || die "Build tools for signing are missing. Run: ~/Android/Sdk/cmdline-tools/latest/bin/sdkmanager 'build-tools;34.0.0'"
[ -f "$KEYSTORE" ] || die "$KEYSTORE is missing"
[ -f "$TOKEN_FILE" ] || die "$TOKEN_FILE is missing"
[ "$(stat -c %a "$TOKEN_FILE")" = 600 ] || die "Run: chmod 600 $TOKEN_FILE"
TOKEN="$(tr -d '[:space:]' < "$TOKEN_FILE")"
[[ "$TOKEN" == github_pat_* ]] || die "$TOKEN_FILE holds no fine-grained token (github_pat_...)"
[ "$(api https://api.github.com/user | json 'd["login"]')" = "$OWNER" ] || die "The token belongs to another account"
RELEASES="$(api "$API/releases?per_page=100")"
[ "$(json "sum(r['tag_name'] == '$TAG' for r in d)" <<< "$RELEASES")" = 0 ] || die "GitHub already has a release or draft for $TAG"
echo "ok: $V (versionCode $CODE), commit $(git rev-parse --short HEAD), previous ${LAST:-none}"
[ "$CHECK_ONLY" = no ] || exit 0

TMP="$(mktemp -d)"
DRAFT=""
cleanup() {
    rm -rf "$TMP"
    if [ -n "$DRAFT" ]; then
        echo "Not published, removing the draft." >&2
        api -X DELETE "$API/releases/$DRAFT" >/dev/null || echo "Please delete the draft for $TAG on GitHub." >&2
    fi
}
trap cleanup EXIT

step "Tests, lint, build"
"$GRADLE" --offline --parallel testDebugUnitTest lintDebug assembleRelease
OUT=app/build/outputs/apk/release
UNSIGNED="$OUT/app-release-unsigned.apk"
"$BUILD_TOOLS/aapt2" dump badging "$UNSIGNED" > "$TMP/badging"
grep -q "versionCode='$CODE' versionName='$V'" "$TMP/badging" || die "The APK has another version"
"$BUILD_TOOLS/aapt2" dump permissions "$UNSIGNED" > "$TMP/perms"
[ -s "$TMP/perms" ] || die "Could not read the permissions of the APK"
if grep -E 'INTERNET|ACCESS_NETWORK_STATE' "$TMP/perms"; then die "The APK has a network permission"; fi

step "Signing"
APK="$OUT/ibd-health-$V.apk"
"$SIGN_TOOLS/apksigner" sign --ks "$KEYSTORE" --out "$APK" "$UNSIGNED"
cert() { "$BUILD_TOOLS/apksigner" verify --print-certs "$1" | sed -nE 's/^.*certificate SHA-256 digest: ([0-9a-f]+)$/\1/p' | sort -u; }
CERT="$(cert "$APK")"
[ -n "$CERT" ] || die "The signature is not valid"
# Phones only accept an update that is signed with the same key as the version before
PREV="$(json "next((a['browser_download_url'] for r in d if not r['draft'] for a in r['assets'] if a['name'].endswith('.apk')), '')" <<< "$RELEASES")"
if [ -n "$PREV" ]; then
    echo "Comparing the key with the latest release ..."
    curl -sSfL -o "$TMP/previous.apk" "$PREV"
    [ "$(cert "$TMP/previous.apk")" = "$CERT" ] || die "Signed with another key than the latest release"
fi
SHA="$(sha256sum "$APK" | cut -d' ' -f1)"

{
    section
    printf '**Auf Deutsch, kurz**\n\n'
    sed -E 's/^• /- /' "fastlane/metadata/android/de-DE/changelogs/$CODE.txt"
    printf '\nRequires Android 14 or newer and a 64-bit ARM device (arm64-v8a). IBD Health is not a medical device.\n\nSHA-256: `%s`\n' "$SHA"
    [ -z "$LAST" ] || printf '\n**Full changelog**: https://github.com/%s/compare/%s...%s\n' "$SLUG" "$LAST" "$TAG"
} > "$TMP/notes.md"

step "Ready to publish"
echo "Commits that become public:"
git log --format='  %h %s' FETCH_HEAD..HEAD
echo "APK: $APK ($(stat -c %s "$APK") bytes)"
echo; cat "$TMP/notes.md"; echo
read -rp "Push main and $TAG and publish the release? Type $V to confirm: " ANSWER
[ "$ANSWER" = "$V" ] || die "Stopped, nothing was published"

step "Publishing"
git diff --quiet HEAD -- || die "Files changed during the build"
git rev-parse -q --verify "refs/tags/$TAG" >/dev/null || TZ=UTC git tag -a "$TAG" -m "IBD Health $V"
git push --atomic origin main "refs/tags/$TAG"
# As a draft first: the release only becomes visible once the APK is complete
python3 -c 'import json,sys; print(json.dumps(dict(tag_name=sys.argv[1], name=sys.argv[2], body=open(sys.argv[3], encoding="utf-8").read(), draft=True)))' \
    "$TAG" "IBD Health $V" "$TMP/notes.md" > "$TMP/release.json"
DRAFT="$(api -X POST -H 'Content-Type: application/json' --data-binary "@$TMP/release.json" "$API/releases" | json 'd["id"]')"
DIGEST="$(api -X POST -H 'Content-Type: application/vnd.android.package-archive' --data-binary "@$APK" \
    "https://uploads.github.com/repos/$SLUG/releases/$DRAFT/assets?name=ibd-health-$V.apk" | json 'd["digest"]')"
[ "$DIGEST" = "sha256:$SHA" ] || die "The uploaded APK differs from the local one"
URL="$(api -X PATCH -H 'Content-Type: application/json' --data '{"draft":false,"make_latest":"true"}' "$API/releases/$DRAFT" | json 'd["html_url"]')"
DRAFT=""
echo "Published: $URL"
