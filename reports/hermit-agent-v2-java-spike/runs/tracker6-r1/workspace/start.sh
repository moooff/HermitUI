#!/usr/bin/env bash
# Start the issue tracker. Requires Java 21 or newer on the machine.
#
#   PORT      listen port        (default 8080)
#   DB_PATH   sqlite database    (default ./tracker.db)
#   STATIC_DIR frontend dir      (default: bundled inside the jar)
set -euo pipefail
cd "$(dirname "$0")"

if ! command -v java >/dev/null 2>&1; then
    echo "ERROR: java not found. Install Java 21 or newer." >&2
    exit 1
fi
java -version 2>&1 | head -1

exec java -jar issue-tracker.jar
