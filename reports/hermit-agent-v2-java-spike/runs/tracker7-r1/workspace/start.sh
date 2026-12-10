#!/usr/bin/env bash
# Start the issue tracker from this folder (works from the unzipped bundle).
# PORT and DB_FILE can be set with environment variables.
set -euo pipefail
cd "$(dirname "$0")"
exec java -jar issue-tracker.jar
