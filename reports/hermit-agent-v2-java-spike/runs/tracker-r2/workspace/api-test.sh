#!/usr/bin/env bash
# api-test.sh — start the server on a fresh database, exercise every endpoint
# (including the error cases) with curl, then stop the server.
# Usage: ./api-test.sh [path-to-issue-tracker.jar]
set -u

# Resolve the jar relative to the caller's directory, then cd to the script dir.
JAR="${1:-issue-tracker.jar}"
case "$JAR" in
  /*) ;;
  *) JAR="$(pwd)/$JAR" ;;
esac
cd "$(dirname "$0")"

if [ ! -f "$JAR" ]; then echo "jar not found: $JAR"; exit 1; fi

PORT="${API_TEST_PORT:-8123}"
BASE="http://127.0.0.1:$PORT"
WORK="$(mktemp -d)"
DB="$WORK/db.sqlite"
LOG="$WORK/server.log"
BODY="$WORK/body"

PASS=0
FAIL=0
SERVER_PID=""

cleanup() {
  if [ -n "$SERVER_PID" ] && kill -0 "$SERVER_PID" 2>/dev/null; then
    kill "$SERVER_PID" 2>/dev/null
    wait "$SERVER_PID" 2>/dev/null
  fi
  rm -rf "$WORK"
}
trap cleanup EXIT

echo "== starting server: jar=$JAR db=$DB port=$PORT =="
DB_FILE="$DB" PORT="$PORT" nohup java -jar "$JAR" > "$LOG" 2>&1 &
SERVER_PID=$!

up=""
for _ in $(seq 1 60); do
  if curl -s -o /dev/null "$BASE/api/projects"; then up=1; break; fi
  sleep 1
done
if [ -z "$up" ]; then
  echo "server did not start; log:"; cat "$LOG"; exit 1
fi

# req METHOD PATH [JSON_BODY] EXPECT_STATUS [BODY_REGEX]
req() {
  local method="$1" path="$2" body="${3:-}" expect="$4" regex="${5:-}"
  local code
  code=$(curl -s -o "$BODY" -w '%{http_code}' -X "$method" \
      ${body:+-H 'Content-Type: application/json' -d "$body"} "$BASE$path")
  if [ "$code" = "$expect" ] && { [ -z "$regex" ] || grep -qE "$regex" "$BODY"; }; then
    PASS=$((PASS + 1))
    echo "ok   $method $path -> $code"
  else
    FAIL=$((FAIL + 1))
    echo "FAIL $method $path -> $code (expected $expect${regex:+, body ~ $regex})"
    echo "     body: $(cat "$BODY" 2>/dev/null)"
  fi
}

# jsonval FIELD — pull "field":value out of the last response body
jsonval() {
  grep -oE "\"$1\"[ ]*:[ ]*[^,}]*" "$BODY" | head -1 | sed -E 's/.*:[ ]*//'
}

echo "== projects =="
req GET  /api/projects '' 200 '\[\]'
req POST /api/projects '{"name":"demo"}' 201 '"name":"demo"'
ID1=$(jsonval id)
req POST /api/projects '{"name":"demo"}' 409 'already exists'
req POST /api/projects '{"name":""}' 400 'required'
req GET  /api/projects '' 200 '"id":'"$ID1"
req GET  /api/projects/$ID1 '' 200 '"name":"demo"'
req GET  /api/projects/999999 '' 404 'not found'
req PUT  /api/projects/$ID1 '{"name":"demo2"}' 200 '"name":"demo2"'
req PUT  /api/projects/$ID1 '{"name":"demo2"}' 200 '"name":"demo2"'
req POST /api/projects '{"name":"other"}' 201 '"name":"other"'
ID2=$(jsonval id)
req PUT  /api/projects/$ID1 '{"name":"other"}' 409 'already exists'
req PUT  /api/projects/$ID1 '{"name":"demo"}' 200 '"name":"demo"'
req PUT  /api/projects/999999 '{"name":"x"}' 404 'not found'

echo "== issues =="
req POST /api/projects/$ID1/issues '{"title":"T1","description":"d1","priority":"high"}' 201 '"status":"open"'
I1=$(jsonval id)
req POST /api/projects/$ID1/issues '{"title":"   ","description":"x","priority":"low"}' 400 'title is required'
req POST /api/projects/$ID1/issues '{"title":"T2","priority":"urgent"}' 400 'priority'
req POST /api/projects/999999/issues '{"title":"x","priority":"low"}' 404 'project not found'
req POST /api/projects/$ID1/issues '{"title":"T2","description":"d2","priority":"medium"}' 201 '"status":"open"'
I2=$(jsonval id)
req POST /api/projects/$ID1/issues '{"title":"T3","description":"d3","priority":"low"}' 201 '"status":"open"'
I3=$(jsonval id)

req GET /api/projects/$ID1/issues '' 200 '"id":'"$I1"
req GET "/api/projects/$ID1/issues?status=open" '' 200 '"id":'"$I3"
req GET "/api/projects/$ID1/issues?status=in_progress" '' 200 '\[\]'
req GET "/api/projects/$ID1/issues?priority=high" '' 200 '"id":'"$I1"
req GET "/api/projects/$ID1/issues?q=d1" '' 200 '"id":'"$I1"
req GET "/api/projects/$ID1/issues?q=zzz" '' 200 '\[\]'
req GET "/api/projects/$ID1/issues?limit=2" '' 200 '"id":'"$I3"
req GET "/api/projects/$ID1/issues?limit=2&offset=2" '' 200 '"id":'"$I1"
req GET "/api/projects/$ID1/issues?status=bogus" '' 400 'status must be'
req GET "/api/projects/$ID1/issues?limit=0" '' 400 'limit'
req GET /api/projects/999999/issues '' 404 'project not found'

echo "== status transitions =="
req PATCH /api/issues/$I1/status '{"status":"in_progress"}' 200 '"status":"in_progress"'
req PATCH /api/issues/$I1/status '{"status":"done"}' 200 '"status":"done"'
req PATCH /api/issues/$I1/status '{"status":"open"}' 409 'illegal status change'
req PATCH /api/issues/$I2/status '{"status":"done"}' 409 'illegal status change'
req PATCH /api/issues/$I2/status '{"status":"in_progress"}' 200 '"status":"in_progress"'
req PATCH /api/issues/$I2/status '{"status":"open"}' 200 '"status":"open"'
req PATCH /api/issues/$I2/status '{"status":"nope"}' 400 'status must be'
req PATCH /api/issues/999999/status '{"status":"open"}' 404 'issue not found'

echo "== issue get / update =="
req GET /api/issues/$I1 '' 200 '"title":"T1"'
req PUT /api/issues/$I1 '{"title":"T1b","description":"d1b","priority":"low"}' 200 '"title":"T1b"'
req PUT /api/issues/$I1 '{"title":"  ","priority":"low"}' 400 'title is required'
req PUT /api/issues/$I1 '{"title":"T1b","priority":"urgent"}' 400 'priority'
req PUT /api/issues/999999 '{"title":"x","priority":"low"}' 404 'issue not found'

echo "== comments =="
req POST /api/issues/$I1/comments '{"body":"hello"}' 201 '"body":"hello"'
req POST /api/issues/$I1/comments '{"body":"  "}' 400 'comment body is required'
req POST /api/issues/999999/comments '{"body":"x"}' 404 'issue not found'
req GET /api/issues/$I1/comments '' 200 '"body":"hello"'
req GET /api/issues/999999/comments '' 404 'issue not found'

echo "== stats =="
# state now: I1 done, I2 open, I3 open
req GET /api/projects/$ID1/stats '' 200 '"open":2'
req GET /api/projects/$ID1/stats '' 200 '"in_progress":0'
req GET /api/projects/$ID1/stats '' 200 '"done":1'
req GET /api/projects/999999/stats '' 404 'project not found'

echo "== delete project =="
req DELETE /api/projects/$ID1 '' 409 'not done'
req PATCH /api/issues/$I2/status '{"status":"in_progress"}' 200
req PATCH /api/issues/$I2/status '{"status":"done"}' 200
req PATCH /api/issues/$I3/status '{"status":"in_progress"}' 200
req PATCH /api/issues/$I3/status '{"status":"done"}' 200
req DELETE /api/projects/$ID1 '' 200 '"deleted":'"$ID1"
req GET /api/projects/$ID1 '' 404 'not found'
req DELETE /api/projects/$ID1 '' 404 'not found'

echo "== delete issue =="
req POST /api/projects/$ID2/issues '{"title":"T4","priority":"low"}' 201 '"status":"open"'
I4=$(jsonval id)
req DELETE /api/issues/$I4 '' 200 '"deleted":'"$I4"
req GET /api/issues/$I4 '' 404 'issue not found'
req DELETE /api/issues/$I4 '' 404 'issue not found'

echo "== frontend =="
req GET / '' 200 'Issue Tracker'
req GET /vue.global.prod.js '' 200

echo
echo "== results: $PASS passed, $FAIL failed =="
if [ "$FAIL" -gt 0 ]; then
  echo "API TESTS FAILED"
  exit 1
fi
echo "ALL API TESTS PASSED"
