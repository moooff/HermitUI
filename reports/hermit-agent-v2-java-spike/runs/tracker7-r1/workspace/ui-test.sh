#!/usr/bin/env bash
# UI test: starts the server on a fresh database, drives the frontend with
# check-page (project create, issue create, open + comment, allowed and
# disallowed status moves), stops the server and fails on any problem.
set -uo pipefail
cd "$(dirname "$0")"

PORT="${UI_TEST_PORT:-8097}"
DB=/tmp/ui-test.db
rm -f "$DB" "$DB"-wal "$DB"-shm
JAR=dist/issue-tracker.jar
BASE="http://localhost:$PORT"

[ -f "$JAR" ] || { echo "missing $JAR (run ./build.sh first)"; exit 1; }

# start server
DB_FILE="$DB" PORT="$PORT" nohup java -jar "$JAR" > /tmp/ui-test-server.log 2>&1 &
PID=$!
trap 'kill "$PID" 2>/dev/null; rm -f "$DB" "$DB"-wal "$DB"-shm' EXIT

# wait up to 60s for it to answer
for i in $(seq 1 60); do
  if curl -s --max-time 2 "$BASE/api/projects" >/dev/null 2>&1; then break; fi
  sleep 0.5
done
curl -s --max-time 2 "$BASE/api/projects" >/dev/null 2>&1 || { echo "server did not start"; exit 1; }

FAIL=0
run() {
  local name="$1"; shift
  echo "-- $name"
  if check-page "$@" > /tmp/ui-test-$name.log 2>&1; then
    echo "   ok"
  else
    echo "   FAIL (see /tmp/ui-test-$name.log)"
    tail -20 /tmp/ui-test-$name.log | sed 's/^/   /'
    FAIL=1
  fi
}

# 1. happy path: create project, create issue, open it, add a comment
run happy \
  "$BASE/" \
  --fill 'input[placeholder="New project name"]' 'Website' \
  --click 'button.primary' \
  --click 'text=New issue' \
  --fill '.modal input' 'Login bug' \
  --click 'text=Create issue' \
  --click '.card strong' \
  --fill 'input[placeholder="Add a comment…"]' 'Reproduced on staging.' \
  --click '.comment-form button'

# 2. disallowed status move (open -> done) shows the server's 409 error
run disallowed-move \
  "$BASE/" \
  --fill 'input[placeholder="New project name"]' 'Website' \
  --click 'button.primary' \
  --click 'text=New issue' \
  --fill '.modal input' 'Direct done attempt' \
  --click 'text=Create issue' \
  --select '.card select' 'done'

# 3. allowed status move (open -> in_progress)
run allowed-move \
  "$BASE/" \
  --fill 'input[placeholder="New project name"]' 'Website' \
  --click 'button.primary' \
  --click 'text=New issue' \
  --fill '.modal input' 'Move me' \
  --click 'text=Create issue' \
  --select '.card select' 'in_progress'

if [ "$FAIL" -eq 0 ]; then echo "UI tests OK"; else echo "UI tests FAILED"; fi
exit "$FAIL"
