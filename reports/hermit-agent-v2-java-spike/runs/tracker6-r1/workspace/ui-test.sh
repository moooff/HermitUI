#!/usr/bin/env bash
# ui-test.sh — exercise the frontend with check-page against a fresh server.
set -u
cd "$(dirname "$0")"

PORT="${UI_PORT:-8091}"
BASE="http://localhost:${PORT}"
JAR="dist/issue-tracker.jar"
DB="$(mktemp -u).db"

[ -f "$JAR" ] || { echo "missing $JAR (run build.sh)"; exit 1; }

# start a fresh server
DB_PATH="$DB" PORT="$PORT" nohup java -jar "$JAR" > /tmp/ui-test.log 2>&1 &
PID=$!
trap 'kill "$PID" 2>/dev/null; rm -f "$DB"' EXIT

up=0
for i in $(seq 1 60); do
  if curl -s --max-time 2 -o /dev/null -w '%{http_code}' "$BASE/" | grep -q 200; then up=1; break; fi
  sleep 1
done
[ "$up" = 1 ] || { echo "server did not start"; cat /tmp/ui-test.log; exit 1; }
echo "server up on :$PORT (pid $PID)"

fail=0
run() {
  local name="$1"; shift
  echo "== $name =="
  if check-page "$BASE/" "$@" > /tmp/ui-test.out 2>&1; then
    echo "ok"
  else
    echo "FAILED"; tail -30 /tmp/ui-test.out; fail=1
  fi
}

# 1. create a project and see the board
run "create project" \
  --fill 'input[placeholder="New project name"]' 'Demo' \
  --click 'text=Create project'

# 2. create an issue and see it in the Open column
run "create issue" \
  --fill 'input[placeholder="Issue title (required)"]' 'Fix login bug' \
  --fill 'input[placeholder="Description"]' 'Users cannot log in' \
  --click 'text=Create issue'

# 3. move open -> in_progress, then open the issue detail
run "move + open detail" \
  --click 'text=Start' \
  --click 'text=Fix login bug'

# 4. add a comment
run "add comment" \
  --click 'text=Fix login bug' \
  --fill 'textarea[placeholder="Add a comment…"]' 'Investigating the auth flow' \
  --click 'text=Add comment'

# 5. empty title shows the error banner
run "empty title error" \
  --fill 'input[placeholder="Issue title (required)"]' '' \
  --click 'text=Create issue'

# verify the error banner text actually appears
if grep -q "Issue title is required" /tmp/ui-test.out; then echo "error banner ok"; else echo "error banner MISSING"; fail=1; fi

rm -f "$DB"
if [ "$fail" = 0 ]; then echo "UI TESTS PASSED"; else echo "UI TESTS FAILED"; exit 1; fi
