#!/usr/bin/env bash
# Run the issue tracker from the project root (uses the built jar in dist/).
# Build it first with ./build.sh if dist/issue-tracker.jar is missing.
set -euo pipefail
cd "$(dirname "$0")"
if [[ ! -f dist/issue-tracker.jar ]]; then
  echo "dist/issue-tracker.jar not found; run ./build.sh first." >&2
  exit 1
fi
exec java -jar dist/issue-tracker.jar
