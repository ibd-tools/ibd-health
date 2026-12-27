#!/usr/bin/env bash
# Our own F-Droid repository: signs an index over the APKs of the GitHub releases and puts it on GitHub Pages.
# The APKs are the published ones, byte for byte; only the index is signed here, with a key of its own.
#   tools/fdroid_repo.sh init      once: creates the key of the repository; keytool asks for a password
#   tools/fdroid_repo.sh build     downloads the latest releases and builds the repository, publishes nothing
#   tools/fdroid_repo.sh publish   build, then asks once and pushes to github.com/ibd-tools/fdroid
# Run it after tools/release.sh. Needs fdroidserver (pipx install fdroidserver) and
# rsvg-convert (sudo apt install librsvg2-bin).
# Never lose or replace the key: everyone who added the repository would have to add it again.
set -euo pipefail
cd "$(dirname "$0")/.."

SLUG=ibd-tools/ibd-health
OWNER=ibd-tools
APP_ID=io.github.ibd_tools.ibdhealth
# Certificate of the released APKs; an APK signed with anything else is refused
APP_CERT=4e99c94719d1ff52a2c82d66b0e07625b7b525aefa6938dc267f87840ddfb77d
REMOTE=git@github-anon:$OWNER/fdroid.git
URL=https://$OWNER.github.io/fdroid/repo
KEEP="${KEEP:-3}"   # versions on offer; GitHub Pages allows 1 GB in total
KEYSTORE="${FDROID_KEYSTORE:-$HOME/keys/ibd-tools-fdroid.p12}"
KEY_ALIAS=fdroid
WORK="${FDROID_WORK:-$PWD/build/fdroid}"
FDROID="${FDROID:-fdroid}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
BUILD_TOOLS="${BUILD_TOOLS:-$ANDROID_HOME/build-tools/35.0.0}"

die() { echo "ERROR: $*" >&2; exit 1; }
step() { echo; echo "== $*"; }

init() {
    [ ! -e "$KEYSTORE" ] || die "$KEYSTORE exists already"
    mkdir -p "$(dirname "$KEYSTORE")"
    (umask 077; keytool -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 -alias "$KEY_ALIAS" \
        -keyalg RSA -keysize 4096 -sigalg SHA256withRSA -validity 10000 -dname "CN=$OWNER, OU=F-Droid")
    echo "Created $KEYSTORE. Back up the file and its password now."
}

build() {
    command -v "$FDROID" >/dev/null || die "fdroidserver is missing: pipx install fdroidserver"
    command -v rsvg-convert >/dev/null || die "rsvg-convert is missing: sudo apt install librsvg2-bin"
    [ -f "$KEYSTORE" ] || die "$KEYSTORE is missing: tools/fdroid_repo.sh init"
    if [ -z "${FDROID_KEY_STORE_PASS:-}" ]; then
        read -rsp "Password of $KEYSTORE: " FDROID_KEY_STORE_PASS; echo
    fi
    export FDROID_KEY_STORE_PASS
    FINGERPRINT="$(keytool -list -v -keystore "$KEYSTORE" -alias "$KEY_ALIAS" -storepass:env FDROID_KEY_STORE_PASS |
        sed -nE 's/^[[:space:]]*SHA-?256: ([0-9A-F:]+)$/\1/p' | tr -d ':' | head -1 || true)"
    [ -n "$FINGERPRINT" ] || die "Could not open the key: wrong password?"

    step "Downloading the latest $KEEP releases"
    mkdir -p "$WORK/apks"
    rm -rf "$WORK/site"
    mkdir -p "$WORK/site/repo" "$WORK/site/metadata/$APP_ID"
    curl -sSf "https://api.github.com/repos/$SLUG/releases?per_page=30" | python3 -c '
import json, re, sys
rows = [(r["tag_name"], a["name"], a["digest"], a["browser_download_url"])
        for r in json.load(sys.stdin) if not r["draft"] and not r["prerelease"]
        for a in r["assets"] if a["name"].endswith(".apk")]
for tag, name, digest, url in rows[:int(sys.argv[1])]:
    assert re.fullmatch(r"v[0-9.]+", tag) and re.fullmatch(r"[\w.-]+\.apk", name), (tag, name)
    print(tag, name, digest.removeprefix("sha256:"), url)' "$KEEP" > "$WORK/releases"
    [ -s "$WORK/releases" ] || die "No releases found"
    local tag name sha url
    while read -r tag name sha url; do
        if ! echo "$sha  $WORK/apks/$name" | sha256sum -c --status 2>/dev/null; then
            curl -sSfL -o "$WORK/apks/$name" "$url"
            echo "$sha  $WORK/apks/$name" | sha256sum -c --status || die "$name: wrong checksum"
        fi
        [ "$("$BUILD_TOOLS/apksigner" verify --print-certs "$WORK/apks/$name" |
            sed -nE 's/^.*certificate SHA-256 digest: ([0-9a-f]+)$/\1/p' | sort -u)" = "$APP_CERT" ] || die "$name: signed with another key"
        cp "$WORK/apks/$name" "$WORK/site/repo/"
        echo "  $tag  $name"
    done < "$WORK/releases"

    step "Building the index"
    # Texts and screenshots as they were in the latest release, not what is being worked on
    read -r tag _ < "$WORK/releases"
    git archive "$tag" fastlane/metadata/android | tar -x -C "$WORK/site/metadata/$APP_ID" --strip-components=3
    # The app only has a vector icon, which F-Droid clients cannot take from the APK
    rsvg-convert -w 512 -h 512 -o "$WORK/site/icon.png" docs/icon.svg
    local l
    for l in en-US de-DE; do
        mkdir -p "$WORK/site/metadata/$APP_ID/$l/images"
        cp "$WORK/site/icon.png" "$WORK/site/metadata/$APP_ID/$l/images/icon.png"
    done
    cat > "$WORK/site/metadata/$APP_ID.yml" <<YML
AntiFeatures:
  NonFreeAssets:
    en-US: Contains LOINC codes and names. The LOINC license allows free use and redistribution, but not changed contents.
    de-DE: Enthält Codes und Namen aus LOINC. Die LOINC-Lizenz erlaubt freie Nutzung und Weitergabe, aber keine Änderung der Inhalte.
Categories:
  - Health Manager
License: AGPL-3.0-only
AuthorName: $OWNER
SourceCode: https://github.com/$SLUG
IssueTracker: https://github.com/$SLUG/issues
Changelog: https://github.com/$SLUG/blob/HEAD/CHANGELOG.md
AutoName: IBD Health
AllowedAPKSigningKeys: $APP_CERT
YML
    cat > "$WORK/site/config.yml" <<YML
sdk_path: $ANDROID_HOME
repo_url: $URL
repo_name: IBD Health
repo_icon: icon.png
repo_description: The releases of IBD Health, signed by the developer. Not run by f-droid.org.
archive_older: 0
repo_keyalias: $KEY_ALIAS
keystore: $KEYSTORE
keystorepass: {env: FDROID_KEY_STORE_PASS}
keypass: {env: FDROID_KEY_STORE_PASS}
YML
    chmod 600 "$WORK/site/config.yml"
    (cd "$WORK/site" && "$FDROID" update)

    # Only what clients need: no build status, which holds details of this computer
    rm -rf "$WORK/public"
    mkdir -p "$WORK/public"
    cp -r "$WORK/site/repo" "$WORK/public/repo"
    rm -rf "$WORK/public/repo/status"
    touch "$WORK/public/.nojekyll"
    cat > "$WORK/public/README.md" <<MD
# F-Droid repository of IBD Health

Add this address in F-Droid or another client for F-Droid repositories:

\`$URL?fingerprint=$FINGERPRINT\`

It offers the last $KEEP versions, the same files as the [releases](https://github.com/$SLUG/releases).
Source code, issues and documentation: [$SLUG](https://github.com/$SLUG).
MD
    python3 - "$WORK/public/repo/index-v2.json" "$APP_ID" "$(wc -l < "$WORK/releases")" <<'PY' || die "The index is incomplete"
import json, sys
app = json.load(open(sys.argv[1], encoding="utf-8"))["packages"][sys.argv[2]]
names = [v["manifest"]["versionName"] for v in app["versions"].values()]
print("Versions:", ", ".join(names), "| languages:", ", ".join(app["metadata"]["summary"]),
      "| screenshots:", sum(map(len, app["metadata"].get("screenshots", {}).get("phone", {}).values())))
print("Icon:", ", ".join(app["metadata"].get("icon", {})) or "missing")
sys.exit(len(names) != int(sys.argv[3]) or not app["metadata"].get("icon"))
PY
    # Everything here becomes public: nothing may point to this computer
    if grep -rIlF -e "$HOME" -e "$(hostname)" -e "$(id -un)" "$WORK/public"; then die "The files above name this computer or user"; fi
    echo "Size: $(du -sh "$WORK/public" | cut -f1) in $WORK/public"
    echo "Address: $URL?fingerprint=$FINGERPRINT"
}

publish() {
    local mail answer
    mail="$(git config user.email)"
    [ "$(git config user.name)" = "$OWNER" ] && [[ "$mail" == *"+$OWNER@users.noreply.github.com" ]] || die "Git identity is not $OWNER with the noreply address"
    build
    step "Ready to publish"
    (cd "$WORK/public" && find . -type f | sort)
    read -rp "Replace the contents of $REMOTE with these files? Type yes to confirm: " answer
    [ "$answer" = yes ] || die "Stopped, nothing was published"
    # One commit without history, otherwise every release would add 90 MB for good
    rm -rf "$WORK/public/.git"
    git -C "$WORK/public" init -q -b main
    git -C "$WORK/public" add -A
    TZ=UTC git -C "$WORK/public" -c user.name="$OWNER" -c user.email="$mail" -c commit.gpgsign=false commit -q -m "Update repository"
    git -C "$WORK/public" push --force "$REMOTE" main
    echo "Published. GitHub Pages needs a few minutes: $URL"
}

case "${1:-}" in
    init|build|publish) "$1" ;;
    *) die "Usage: tools/fdroid_repo.sh init|build|publish" ;;
esac
