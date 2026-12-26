#!/usr/bin/env bash
# Prints a release's notes: scripts/release-notes.sh <build> <version> <previous release's commit> <file with its notes>
# What's new in this build is the lines added to WHATS_NEW.md since the previous release, or
# the commits' titles if there are none. The builds before it follow, from the previous
# release's own notes, so whoever skipped some sees all they missed. The app reads the
# "### Build <n>" sections (Updater.kt, whatsNew).
set -euo pipefail
build=$1 ver=$2 prev=$3 before=$4
new=
if [ -n "$prev" ] && git cat-file -e "$prev^{commit}" 2>/dev/null; then
  new=$(git diff -U0 "$prev" HEAD -- WHATS_NEW.md | sed -n 's/^+\(- .*\)/\1/p')
  [ -n "$new" ] || new=$(git log --no-merges --format='- %s' "$prev..HEAD")
else
  new=$(git log -1 --format='- %s')
fi
printf "## What's new\n\n### Build %s\n%s\n" "$build" "${new:-- The same app, built again.}"
# The 19 builds before.
awk '/^---$/ { on = 0 } /^### Build [0-9]+$/ { on = ++n < 20 } on && /^(### |- )/ { if (/^###/) print ""; print }' "$before"
printf '\n---\nAeri for Android %s, for arm64 phones. An unofficial port of Aeri (grapedjuice/ytm-rs), not made or supported by its developer. Built from %s.\n' "$ver" "$(git log -1 --format=%h)"
