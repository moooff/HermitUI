#!/bin/sh
# End-to-end API tests: starts the server on a fresh database, exercises every
# endpoint with curl (including error cases), stops the server, and fails on
# any mismatch.
#
# Usage: ./api-test.sh [base-url]
#   base-url  default http://localhost:8080. When given, the script tests an
#   already running server (used to test the deployed bundle) instead of
#   starting its own.
set -u
cd "$(dirname "$0")"

PORT="${PORT:-8099}"
BASE="${1:-http://localhost:$PORT}"
OWN_SERVER=0
if [ "$#" -ge 1 ]; then
  PORT_USED=$(echo "$BASE" | sed 's/.*:\([0-9]*\)\/.*/\1/')
else
  DB=$(mktemp -d)/test.db
  # compile if needed
  if [ ! -d build/classes ]; then
    echo "== compiling =="
    mkdir -p build/classes
    find src/main/java -name '*.java' > build/sources.txt
    javac -d build/classes @build/sources.txt
  fi
  SQLITE=/usr/share/java/sqlite-jdbc.jar
  PORT="$PORT" DB_FILE="$DB" nohup java -cp "build/classes:$SQLITE" issuetracker.Main > build/server.log 2>&1 &
  SERVER_PID=$!
  OWN_SERVER=1
fi

FAILURES=0
CHECKS=0

fail() { FAILURES=$((FAILURES+1)); echo "FAIL: $*"; }
ok()   { CHECKS=$((CHECKS+1)); echo "  ok: $*"; }

# check <label> <expected-status> <expected-body-substring> <curl args...>
check() {
  label="$1"; expect_status="$2"; expect_body="$3"; shift 3
  body_file=$(mktemp)
  status=$(curl -s -o "$body_file" -w '%{http_code}' "$@")
  if [ "$status" != "$expect_status" ]; then
    fail "$label: expected HTTP $expect_status, got $status (body: $(cat "$body_file"))"
    rm -f "$body_file"; return
  fi
  if [ -n "$expect_body" ] && ! grep -q -- "$expect_body" "$body_file"; then
    fail "$label: expected body to contain '$expect_body', got: $(cat "$body_file")"
    rm -f "$body_file"; return
  fi
  ok "$label"
  rm -f "$body_file"
}

# field <json> <key> -> raw JSON value following "key":
field() { echo "$1" | grep -o "\"$2\"\s*:\s*[^,}]*" | head -1 | sed 's/.*:\s*//'; }

cleanup() {
  if [ "$OWN_SERVER" = "1" ] && [ -n "${SERVER_PID:-}" ]; then
    kill "$SERVER_PID" 2>/dev/null || true
  fi
}
trap cleanup EXIT

if [ "$OWN_SERVER" = "1" ]; then
  echo "== waiting for server on $BASE =="
  i=0
  until curl -s -o /dev/null --max-time 2 "$BASE/api/projects"; do
    i=$((i+1))
    if [ $i -gt 30 ]; then echo "server did not start"; cat build/server.log; exit 1; fi
    sleep 1
  done
fi

echo "== projects =="
check "create project" 201 '"name":"TestProj"' \
  -X POST -H 'Content-Type: application/json' -d '{"name":"TestProj"}' "$BASE/api/projects"
PID=$(curl -s -X POST -H 'Content-Type: application/json' -d '{"name":"Second"}' "$BASE/api/projects" | sed 's/.*"id":\([0-9]*\).*/\1/')
check "duplicate project name -> 409" 409 'already exists' \
  -X POST -H 'Content-Type: application/json' -d '{"name":"TestProj"}' "$BASE/api/projects"
check "blank project name -> 400" 400 'required' \
  -X POST -H 'Content-Type: application/json' -d '{"name":"  "}' "$BASE/api/projects"
check "list projects" 200 'TestProj' "$BASE/api/projects"

check "get project" 200 '"name":"TestProj"' "$BASE/api/projects/1"
check "rename project" 200 '"name":"Renamed"' \
  -X PUT -H 'Content-Type: application/json' -d '{"name":"Renamed"}' "$BASE/api/projects/1"
check "rename to existing name -> 409" 409 'already exists' \
  -X PUT -H 'Content-Type: application/json' -d '{"name":"Second"}' "$BASE/api/projects/1"
check "get missing project -> 404" 404 'not found' "$BASE/api/projects/99999"

echo "== issues =="
check "create issue" 201 '"status":"open"' \
  -X POST -H 'Content-Type: application/json' -d '{"title":"Login bug","description":"form crashes on submit","priority":"high"}' \
  "$BASE/api/projects/1/issues"
IID=$(curl -s -X POST -H 'Content-Type: application/json' -d '{"title":"Docs update","priority":"low"}' \
  "$BASE/api/projects/1/issues" | sed 's/.*"id":\([0-9]*\).*/\1/')
check "create issue with blank title -> 400" 400 'required' \
  -X POST -H 'Content-Type: application/json' -d '{"title":""}' "$BASE/api/projects/1/issues"
check "create issue on missing project -> 404" 404 'not found' \
  -X POST -H 'Content-Type: application/json' -d '{"title":"x"}' "$BASE/api/projects/99999/issues"
check "unknown priority -> 400" 400 'priority' \
  -X POST -H 'Content-Type: application/json' -d '{"title":"x","priority":"urgent"}' "$BASE/api/projects/1/issues"

check "list issues" 200 'Login bug' "$BASE/api/projects/1/issues"
check "filter by status" 200 '"total":2' "$BASE/api/projects/1/issues?status=open"
check "filter by status none" 200 '"total":0' "$BASE/api/projects/1/issues?status=done"
check "filter by priority" 200 'Login bug' "$BASE/api/projects/1/issues?priority=high"
check "search q (title)" 200 'Login bug' "$BASE/api/projects/1/issues?q=login"
check "search q (description)" 200 'Login bug' "$BASE/api/projects/1/issues?q=crashes"
check "search q no match" 200 '"total":0' "$BASE/api/projects/1/issues?q=zzznothing"
check "paging limit" 200 '"total":2' "$BASE/api/projects/1/issues?limit=1&offset=0"
check "paging offset" 200 '"total":2' "$BASE/api/projects/1/issues?limit=1&offset=1"
check "bad limit -> 400" 400 'number' "$BASE/api/projects/1/issues?limit=abc"
check "bad status filter -> 400" 400 'status' "$BASE/api/projects/1/issues?status=closed"

check "get issue" 200 'Login bug' "$BASE/api/issues/1"
check "update issue" 200 '"title":"Login bug fixed"' \
  -X PUT -H 'Content-Type: application/json' -d '{"title":"Login bug fixed","description":"still here","priority":"medium"}' \
  "$BASE/api/issues/1"
check "update with blank title -> 400" 400 'required' \
  -X PUT -H 'Content-Type: application/json' -d '{"title":""}' "$BASE/api/issues/1"
check "get missing issue -> 404" 404 'not found' "$BASE/api/issues/99999"

echo "== status transitions =="
check "open -> in_progress" 200 '"status":"in_progress"' \
  -X PUT -H 'Content-Type: application/json' -d '{"status":"in_progress"}' "$BASE/api/issues/1/status"
check "in_progress -> open" 200 '"status":"open"' \
  -X PUT -H 'Content-Type: application/json' -d '{"status":"open"}' "$BASE/api/issues/1/status"
check "open -> done rejected -> 409" 409 "can't move" \
  -X PUT -H 'Content-Type: application/json' -d '{"status":"done"}' "$BASE/api/issues/1/status"
check "open -> in_progress again" 200 '"status":"in_progress"' \
  -X PUT -H 'Content-Type: application/json' -d '{"status":"in_progress"}' "$BASE/api/issues/1/status"
check "in_progress -> done" 200 '"status":"done"' \
  -X PUT -H 'Content-Type: application/json' -d '{"status":"done"}' "$BASE/api/issues/1/status"
check "done -> open rejected -> 409" 409 "can't move" \
  -X PUT -H 'Content-Type: application/json' -d '{"status":"open"}' "$BASE/api/issues/1/status"
check "unknown status -> 400" 400 'status' \
  -X PUT -H 'Content-Type: application/json' -d '{"status":"closed"}' "$BASE/api/issues/1/status"
check "status change on missing issue -> 404" 404 'not found' \
  -X PUT -H 'Content-Type: application/json' -d '{"status":"open"}' "$BASE/api/issues/99999/status"
# reset issue 1 to open for delete-project test


echo "== comments =="
check "add comment" 201 '"body":"looks broken"' \
  -X POST -H 'Content-Type: application/json' -d '{"author":"ann","body":"looks broken"}' "$BASE/api/issues/1/comments"
check "add comment without author" 201 '"author":""' \
  -X POST -H 'Content-Type: application/json' -d '{"body":"second note"}' "$BASE/api/issues/1/comments"
check "blank comment -> 400" 400 'required' \
  -X POST -H 'Content-Type: application/json' -d '{"body":"  "}' "$BASE/api/issues/1/comments"
check "list comments" 200 'looks broken' "$BASE/api/issues/1/comments"
check "comments on missing issue -> 404" 404 'not found' "$BASE/api/issues/99999/comments"

echo "== stats =="
check "project stats" 200 '"open":1' "$BASE/api/projects/1/stats"
check "stats of missing project -> 404" 404 'not found' "$BASE/api/projects/99999/stats"

echo "== delete rules =="
# project 1 has non-done issues -> 409
check "delete project with open issues -> 409" 409 'not done' -X DELETE "$BASE/api/projects/1"
# finish all issues of project 1
curl -s -X PUT -H 'Content-Type: application/json' -d '{"status":"in_progress"}' "$BASE/api/issues/$IID/status" >/dev/null
curl -s -X PUT -H 'Content-Type: application/json' -d '{"status":"done"}' "$BASE/api/issues/$IID/status" >/dev/null
curl -s -X PUT -H 'Content-Type: application/json' -d '{"status":"in_progress"}' "$BASE/api/issues/1/status" >/dev/null
curl -s -X PUT -H 'Content-Type: application/json' -d '{"status":"done"}' "$BASE/api/issues/1/status" >/dev/null
check "delete project with all done -> 204" 204 '' -X DELETE "$BASE/api/projects/1"
check "deleted project gone -> 404" 404 'not found' "$BASE/api/projects/1"

echo "== issue delete =="
NEW=$(curl -s -X POST -H 'Content-Type: application/json' -d '{"title":"To delete"}' "$BASE/api/projects/2/issues" | sed 's/.*"id":\([0-9]*\).*/\1/')
check "delete issue" 204 '' -X DELETE "$BASE/api/issues/$NEW"
check "deleted issue gone -> 404" 404 'not found' "$BASE/api/issues/$NEW"

echo "== unknown endpoint =="
check "unknown api path -> 404" 404 'error' "$BASE/api/nope"

echo
if [ "$FAILURES" -gt 0 ]; then
  echo "$FAILURES of $CHECKS checks FAILED"
  exit 1
fi
echo "All $CHECKS checks passed"
exit 0
