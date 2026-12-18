#!/usr/bin/env bash
set -euo pipefail

# Build all 4 Open Headunit release artifacts in a single Gradle invocation
# to maximize task, NDK/CMake, R8, and build-cache reuse:
#   1. githubDebug APK
#   2. githubRelease APK
#   3. playstoreRelease APK (Amazon Appstore)
#   4. playstoreRelease AAB (Google Play Store)

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$ROOT_DIR"

ALLOW_DIRTY=false
for arg in "$@"; do
    case "$arg" in
        --allow-dirty) ALLOW_DIRTY=true ;;
        -h|--help)
            echo "Usage: $(basename "$0") [--allow-dirty]"
            echo ""
            echo "Builds all 4 release artifacts in one Gradle run and copies them to"
            echo "build/release-artifacts/<versionName>/."
            echo ""
            echo "Signing credentials are read from (in order):"
            echo "  1. key.properties or secrets.properties (gitignored)"
            echo "  2. HEADUNIT_KEYSTORE_PASSWORD / HEADUNIT_KEY_PASSWORD env vars"
            echo "  3. Interactive prompt (hidden input)"
            exit 0
            ;;
        *)
            echo "Unknown argument: $arg" >&2
            exit 1
            ;;
    esac
done

VERSION_NAME="$(sed -n 's/^[[:space:]]*versionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts | head -n1)"
VERSION_CODE="$(sed -n 's/^[[:space:]]*versionCode = \([0-9]*\).*/\1/p' app/build.gradle.kts | head -n1)"

if [[ -z "$VERSION_NAME" || -z "$VERSION_CODE" ]]; then
    echo "Error: Could not read versionName / versionCode from app/build.gradle.kts" >&2
    exit 1
fi

if [[ "$ALLOW_DIRTY" != true ]] && [[ -n "$(git status --porcelain)" ]]; then
    echo "Warning: Working tree has uncommitted changes (BuildConfig.GIT_SHA would be marked -dirty)." >&2
    echo "Commit/stash first or re-run with --allow-dirty." >&2
    exit 1
fi

# Ensure signing credentials are available for release tasks
if [[ ! -f "key.properties" && ! -f "secrets.properties" ]]; then
    if [[ -z "${HEADUNIT_KEYSTORE_PASSWORD:-}" ]]; then
        read -rsp "Keystore password (headunit-release-key.jks): " HEADUNIT_KEYSTORE_PASSWORD
        echo ""
        export HEADUNIT_KEYSTORE_PASSWORD
    fi
    if [[ -z "${HEADUNIT_KEY_PASSWORD:-}" ]]; then
        read -rsp "Key password [Enter = same as keystore password]: " HEADUNIT_KEY_PASSWORD
        echo ""
        if [[ -z "$HEADUNIT_KEY_PASSWORD" ]]; then
            HEADUNIT_KEY_PASSWORD="$HEADUNIT_KEYSTORE_PASSWORD"
        fi
        export HEADUNIT_KEY_PASSWORD
    fi
fi

echo "==> Building Open Headunit v${VERSION_NAME} (versionCode ${VERSION_CODE})..."
echo "    Tasks: assembleGithubDebug assembleGithubRelease assemblePlaystoreRelease bundlePlaystoreRelease"

./gradlew --parallel --build-cache \
    assembleGithubDebug \
    assembleGithubRelease \
    assemblePlaystoreRelease \
    bundlePlaystoreRelease

OUT_DIR="$ROOT_DIR/build/release-artifacts/${VERSION_NAME}"
mkdir -p "$OUT_DIR"

copy_single() {
    local search_dir="$1"
    local pattern="$2"
    local dest_name="$3"
    local found
    found="$(find "$search_dir" -maxdepth 2 -type f -name "$pattern" | head -n1)"
    if [[ -z "$found" ]]; then
        echo "Error: Expected artifact matching $pattern in $search_dir not found!" >&2
        exit 1
    fi
    cp -f "$found" "$OUT_DIR/$dest_name"
}

copy_single "app/build/outputs/apk/github/debug"     "*${VERSION_NAME}*.apk" "open-headunit-${VERSION_NAME}-github-debug.apk"
copy_single "app/build/outputs/apk/github/release"   "*${VERSION_NAME}*.apk" "open-headunit-${VERSION_NAME}-github-release.apk"
copy_single "app/build/outputs/apk/playstore/release" "*${VERSION_NAME}*.apk" "open-headunit-${VERSION_NAME}-playstore-release.apk"
copy_single "app/build/outputs/bundle/playstoreRelease" "*${VERSION_NAME}*.aab" "open-headunit-${VERSION_NAME}-playstore-release.aab"

echo ""
echo "==> All 4 artifacts ready in: $OUT_DIR"
ls -lh "$OUT_DIR"
echo ""
if command -v shasum >/dev/null 2>&1; then
    (cd "$OUT_DIR" && shasum -a 256 *)
fi
