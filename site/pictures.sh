#!/usr/bin/env bash
# Copies each app picture the pages name from harmonic-ui's golden pictures into site/screens,
# so the site always shows what the app draws today. Fails when a page names one that is gone.
set -euo pipefail
cd "$(dirname "$0")"
from=../harmonic-ui/src/test/snapshots/roborazzi
rm -rf screens
grep -rhoE "(file=\"|/screens/)[^\"']+\.png" --include='*.md' . | sed -E 's/^(file="|\/screens\/)//' | sort -u | while read -r picture; do
  [ -f "$from/$picture" ] || { echo "No such picture: $picture" >&2; exit 1; }
  mkdir -p "screens/$(dirname "$picture")"
  cp "$from/$picture" "screens/$picture"
done
echo "$(find screens -name '*.png' | wc -l | tr -d ' ') pictures copied"
