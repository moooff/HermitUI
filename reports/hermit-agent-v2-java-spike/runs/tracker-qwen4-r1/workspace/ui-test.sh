#!/bin/bash
# UI checks against a running server. Usage: ./ui-test.sh [BASE_URL]
# Starts its own server on a fresh database (port 8091) when no URL is given.
set -u
BASE="${1:-}"
SELF_DIR="$(cd "$(dirname "$0")" && pwd)"
STARTED_PID=""
cleanup() {
  if [ -n "$STARTED_PID" ]; then kill "$STARTED_PID" 2>/dev/null; fi
  rm -f /tmp/ui-test.db
}
trap cleanup EXIT

if [ -z "$BASE" ]; then
  rm -f /tmp/ui-test.db
  PORT=8091 DB_FILE=/tmp/ui-test.db nohup java -jar "$SELF_DIR/build/issue-tracker.jar" >/tmp/ui-test-server.log 2>&1 &
  STARTED_PID=$!
  BASE="http://localhost:8091"
  for i in $(seq 1 30); do
    curl -s --max-time 2 "$BASE/api/projects" >/dev/null 2>&1 && break
    sleep 1
  done
fi

fails=0
pass() { echo "ok: $1"; }
fail() { echo "FAIL: $1"; fails=$((fails+1)); }

check_page() {  # check_page <label> <expected-substring> [check-page args...]
  local label="$1" expect="$2"; shift 2
  local out
  out=$(check-page "$@" 2>&1) || { fail "$label (check-page exited non-zero)"; echo "$out" | head -5; return; }
  if grep -q -- "$expect" <<<"$out"; then pass "$label"; else fail "$label (expected '$expect')"; echo "$out" | head -15; fi
}

check_page "page loads" "Issue Tracker" "$BASE/"
check_page "create project via UI" "POST /api/projects 201" "$BASE/" \
  --fill 'input[placeholder="New project name"]' 'UI Project' --click 'text=Create project'
check_page "add issue via UI" "POST /api/projects/1/issues 201" "$BASE/" \
  --fill 'input[placeholder="Issue title"]' 'UI bug' --click 'text=Add issue'
check_page "open issue shows comments" "GET /api/issues/1/comments 200" "$BASE/" \
  --click 'text=UI bug'
check_page "add comment via Enter" "POST /api/issues/1/comments 201" "$BASE/" \
  --click 'text=UI bug' --fill 'input[placeholder="Write a comment"]' 'hello' --press 'input[placeholder="Write a comment"]' Enter
check_page "move issue to in_progress" "PUT /api/issues/1/status 200" "$BASE/" \
  --click 'text=UI bug' --select '.modal select' 'in_progress' --click 'text=Move'
check_page "search filters issues" "q=UI" "$BASE/" \
  --fill 'input[placeholder="Search title/description"]' 'UI' --click 'text=Apply'

if [ "$fails" -eq 0 ]; then echo "All UI checks passed"; exit 0; else echo "$fails UI check(s) failed"; exit 1; fi
