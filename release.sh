#!/usr/bin/env bash
# Builds, tests, signs and uploads the current version to Maven Central, with Docker instead of a local Maven.
#
#   ./release.sh --dry-run   does everything but the upload
#   ./release.sh             uploads; the version must still be published by hand on central.sonatype.com
#
# Needs the token of the server "central" in ~/.m2/settings.xml, and a GPG key: the first secret key, or the one named by GPG_KEY.
set -euo pipefail
cd "$(dirname "$0")"

image=maven:3.9-eclipse-temurin-21
options=()
case "${1:-}" in
    --dry-run) options+=(-DskipPublishing=true) ;;
    '') ;;
    *) echo "Unknown option: $1" >&2; exit 2 ;;
esac

if grep -q -- '-SNAPSHOT</version>' pom.xml; then
    echo "The version is a snapshot: set the version to release first." >&2
    exit 1
fi
if [ ${#options[@]} -eq 0 ] && [ -n "$(git status --porcelain)" ]; then
    echo "There are uncommitted changes: a release must match a commit." >&2
    exit 1
fi

key="${GPG_KEY:-$(gpg --list-secret-keys --with-colons | awk -F: '$1 == "fpr" && !found++ { print $10 }')}"
[ -n "$key" ] || { echo "No GPG key found." >&2; exit 1; }
read -rsp "Passphrase of the GPG key $key: " MAVEN_GPG_PASSPHRASE
echo
MAVEN_GPG_KEY="$(gpg --batch --quiet --pinentry-mode loopback --passphrase-fd 3 --armor --export-secret-keys "$key" 3<<<"$MAVEN_GPG_PASSPHRASE")"
export MAVEN_GPG_KEY MAVEN_GPG_PASSPHRASE

mkdir -p ~/.m2/repository
docker run --rm -u "$(id -u):$(id -g)" -e HOME=/tmp -e MAVEN_CONFIG=/tmp/.m2 -e MAVEN_GPG_KEY -e MAVEN_GPG_PASSPHRASE \
    -v ~/.m2/settings.xml:/settings.xml:ro -v ~/.m2/repository:/repository -v "$PWD":/project -w /project \
    "$image" mvn -B -ntp -s /settings.xml -Dmaven.repo.local=/repository -Prelease -Dgpg.signer=bc "${options[@]}" clean deploy
