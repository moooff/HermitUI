#!/usr/bin/env bash
# Proves the bundle: unzip dist/issue-tracker-1.0.zip into a fresh folder outside the project,
# start it there with start.sh (port and database from the environment), run api-test.sh
# against it, then stop it.
set -euo pipefail
cd "$(dirname "$0")"
ZIP=dist/issue-tracker-1.0.zip
[ -f "$ZIP" ] || { echo "no $ZIP: run ./build.sh first" >&2; exit 2; }
DIR=$(mktemp -d /tmp/tracker-deploy.XXXXXX)
PORT=$((20000 + RANDOM % 20000))
PID=""
cleanup() { if [ -n "$PID" ]; then kill "$PID" 2>/dev/null; wait "$PID" 2>/dev/null || true; fi; rm -rf "$DIR"; }
trap cleanup EXIT

unzip -q "$ZIP" -d "$DIR"
echo "unpacked into $DIR:"; ls -l "$DIR"/issue-tracker-1.0
PORT=$PORT DB_PATH=$DIR/deploy.db "$DIR/issue-tracker-1.0/start.sh" > "$DIR/server.log" 2>&1 &
PID=$!
./api-test.sh --url "http://127.0.0.1:$PORT"
if grep -q "database $DIR/deploy.db" "$DIR/server.log" && [ -s "$DIR/deploy.db" ]; then
  echo "deploy check ok: started from $DIR, database $DIR/deploy.db (from DB_PATH), port $PORT (from PORT)"
else
  echo "deploy check FAILED: the server didn't use DB_PATH"; cat "$DIR/server.log"; exit 1
fi
