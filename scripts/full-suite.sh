#!/usr/bin/env bash
# Verify the final commit. Only GitHub tag/manual builds take signing arguments.
set -eu
cd "$(dirname "$0")/.."
exec python3 -B scripts/verify.py full "$@"
