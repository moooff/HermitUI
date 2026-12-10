#!/usr/bin/env bash
# End-to-end API test: starts the app on a fresh database, exercises every
# endpoint (including error cases), stops the server, fails on any mismatch.
#
# Environment:
#   API_PORT   port to test on            (default 8090)
#   JAR        jar to run                 (default: dist/issue-tracker.jar)
#   BASE       base URL                   (default http://localhost:$API_PORT)
#   DB_PATH    sqlite file for the test   (default: fresh temp file)
set -u
cd "$(dirname "$0")"

PORT="${API_PORT:-8090}"
BASE="${BASE:-http://localhost:$PORT}"
JAR="${JAR:-dist/issue-tracker.jar}"
DB_PATH="${DB_PATH:-$(mktemp -u).db}"
TEST_PID=""

PASS=0
FAIL=0
FAILED_TESTS=()

# check <name> <expected_status> <actual_status> [expected_body_substring] [actual_body]
check() {
    local name="$1" expected="$2" actual="$3"
    local want_sub="${4:-}" have_body="${5:-}"
    if [ "$expected" != "$actual" ]; then
        FAIL=$((FAIL + 1)); FAILED_TESTS+=("$name: status $actual != $expected")
        echo "FAIL  $name  (status $actual, expected $expected)"
        [ -n "$have_body" ] && echo "      body: $have_body"
        return
    fi
    if [ -n "$want_sub" ] && ! printf '%s' "$have_body" | grep -qF -- "$want_sub"; then
        FAIL=$((FAIL + 1)); FAILED_TESTS+=("$name: body missing '$want_sub'")
        echo "FAIL  $name  (body missing '$want_sub')"
        echo "      body: $have_body"
        return
    fi
    PASS=$((PASS + 1))
    echo "ok    $name"
}

# req <name> <expected_status> <method> <path> [json_body] [expected_body_substring]
req() {
    local name="$1" expected="$2" method="$3" path="$4" body="${5:-}" want_sub="${6:-}"
    local out status
    if [ -n "$body" ]; then
        out=$(curl -s --max-time 10 -w $'\n%{http_code}' -X "$method" \
                -H 'Content-Type: application/json' -d "$body" "$BASE$path")
    else
        out=$(curl -s --max-time 10 -w $'\n%{http_code}' -X "$method" "$BASE$path")
    fi
    status="${out##*$'\n'}"
    local bodyout="${out%$'\n'*}"
    check "$name" "$expected" "$status" "$want_sub" "$bodyout"
}

cleanup() {
    if [ -n "$TEST_PID" ] && kill -0 "$TEST_PID" 2>/dev/null; then
        kill "$TEST_PID" 2>/dev/null
        wait "$TEST_PID" 2>/dev/null
    fi
    rm -f "$DB_PATH"
}
trap cleanup EXIT

echo "== Starting server on port $PORT (db: $DB_PATH) =="
if [ ! -f "$JAR" ]; then
    echo "ERROR: jar not found at $JAR (run ./build.sh first)"; exit 1
fi
if curl -s --max-time 2 -o /dev/null "$BASE/api/projects"; then
    echo "ERROR: something is already listening on port $PORT; stop it and retry."; exit 1
fi
PORT="$PORT" DB_PATH="$DB_PATH" STATIC_DIR="static" nohup java -jar "$JAR" > server.log 2>&1 &
TEST_PID=$!

# Wait until the server answers (up to 60 s: JVM + sqlite init can be slow).
up=0
for _ in $(seq 1 60); do
    if curl -s --max-time 2 -o /dev/null "$BASE/api/projects"; then up=1; break; fi
    sleep 1
done
if [ "$up" != "1" ]; then
    echo "ERROR: server did not start; server.log:"; cat server.log; exit 1
fi

# ---------- projects ----------
req "create project" 201 POST /api/projects '{"name":"Alpha"}' '"name":"Alpha"'
PID=$(curl -s "$BASE/api/projects" | jq -r '.[0].id')
req "create duplicate project" 409 POST /api/projects '{"name":"Alpha"}' "already exists"
req "create project missing name" 400 POST /api/projects '{}' "required"
req "create project blank name" 400 POST /api/projects '{"name":"   "}' "required"
req "create second project" 201 POST /api/projects '{"name":"Beta"}' '"name":"Beta"'
PID2=$(curl -s "$BASE/api/projects" | jq -r '.[1].id')
req "list projects" 200 GET /api/projects '"Alpha"'
req "get project" 200 GET "/api/projects/$PID" '"Alpha"'
req "get missing project" 404 GET /api/projects/999 "not found"
req "rename project" 200 PUT "/api/projects/$PID" '{"name":"Alpha2"}' '"Alpha2"'
req "rename to other project name" 409 PUT "/api/projects/$PID" '{"name":"Beta"}' "already exists"
req "rename missing name" 400 PUT "/api/projects/$PID" '{"name":""}' "required"
req "rename back" 200 PUT "/api/projects/$PID" '{"name":"Alpha"}' '"Alpha"'

# ---------- issues ----------
req "create issue" 201 POST "/api/projects/$PID/issues" '{"title":"Login broken","description":"Users cannot log in","priority":"high"}' '"status":"open"'
IID=$(curl -s "$BASE/api/projects/$PID/issues" | jq -r '.[0].id')
req "create issue missing title" 400 POST "/api/projects/$PID/issues" '{"description":"x","priority":"low"}' "required"
req "create issue blank title" 400 POST "/api/projects/$PID/issues" '{"title":"  ","priority":"low"}' "required"
req "create issue bad priority" 400 POST "/api/projects/$PID/issues" '{"title":"x","priority":"urgent"}' "low, medium, high"
req "create issue in other project" 201 POST "/api/projects/$PID2/issues" '{"title":"Beta issue","priority":"low"}' '"status":"open"'
req "create issue in missing project" 404 POST /api/projects/999/issues '{"title":"x"}' "not found"

req "list issues" 200 GET "/api/projects/$PID/issues" '"Login broken"'
req "list issues filter status=open" 200 GET "/api/projects/$PID/issues?status=open" '"Login broken"'
req "list issues filter status=done (empty)" 200 GET "/api/projects/$PID/issues?status=done" '[]'
req "list issues filter status=bogus" 400 GET "/api/projects/$PID/issues?status=bogus" "Status must be"
req "list issues filter priority=high" 200 GET "/api/projects/$PID/issues?priority=high" '"Login broken"'
req "list issues filter priority=low (empty)" 200 GET "/api/projects/$PID/issues?priority=low" '[]'
req "list issues filter priority=bogus" 400 GET "/api/projects/$PID/issues?priority=bogus" "Priority must be"
req "list issues search q=login" 200 GET "/api/projects/$PID/issues?q=login" '"Login broken"'
req "list issues search q in description" 200 GET "/api/projects/$PID/issues?q=log+in" '"Login broken"'
req "list issues search q=zzz (empty)" 200 GET "/api/projects/$PID/issues?q=zzz" '[]'
req "list issues page limit=1 offset=0" 200 GET "/api/projects/$PID/issues?limit=1&offset=0" '"Login broken"'
req "list issues page limit=1 offset=1 (empty)" 200 GET "/api/projects/$PID/issues?limit=1&offset=1" '[]'
req "list issues bad limit" 400 GET "/api/projects/$PID/issues?limit=0" "limit"
req "list issues bad offset" 400 GET "/api/projects/$PID/issues?offset=-1" "offset"

req "get issue" 200 GET "/api/issues/$IID" '"Login broken"'
req "get missing issue" 404 GET /api/issues/999 "not found"
req "update issue" 200 PUT "/api/issues/$IID" '{"title":"Login fixed","description":"patched","priority":"medium"}' '"Login fixed"'
req "update issue missing title" 400 PUT "/api/issues/$IID" '{"title":"","priority":"low"}' "required"
req "update issue bad priority" 400 PUT "/api/issues/$IID" '{"title":"x","priority":"urgent"}' "low, medium, high"

# ---------- status transitions ----------
req "status open->in_progress" 200 PATCH "/api/issues/$IID/status" '{"status":"in_progress"}' '"in_progress"'
req "status in_progress->open" 200 PATCH "/api/issues/$IID/status" '{"status":"open"}' '"open"'
req "status open->done (forbidden)" 409 PATCH "/api/issues/$IID/status" '{"status":"done"}' "Cannot move"
req "status open->in_progress again" 200 PATCH "/api/issues/$IID/status" '{"status":"in_progress"}' '"in_progress"'
req "status in_progress->done" 200 PATCH "/api/issues/$IID/status" '{"status":"done"}' '"done"'
req "status done->open (forbidden)" 409 PATCH "/api/issues/$IID/status" '{"status":"open"}' "Cannot move"
req "status done->in_progress (forbidden)" 409 PATCH "/api/issues/$IID/status" '{"status":"in_progress"}' "Cannot move"
req "status bogus value" 400 PATCH "/api/issues/$IID/status" '{"status":"blocked"}' "Status must be"
req "status missing issue" 404 PATCH /api/issues/999/status '{"status":"done"}' "not found"

# ---------- stats ----------
req "stats" 200 GET "/api/projects/$PID/stats" '{"open":0,"in_progress":0,"done":1}'
req "stats missing project" 404 GET /api/projects/999/stats "not found"

# ---------- comments ----------
req "add comment" 201 POST "/api/issues/$IID/comments" '{"body":"Fixed in v1.1"}' '"Fixed in v1.1"'
req "add second comment" 201 POST "/api/issues/$IID/comments" '{"body":"Thanks!"}' '"Thanks!"'
req "add comment missing body" 400 POST "/api/issues/$IID/comments" '{"body":"  "}' "required"
req "add comment on missing issue" 404 POST /api/issues/999/comments '{"body":"hi"}' "not found"
req "list comments" 200 GET "/api/issues/$IID/comments" '"Fixed in v1.1"'
req "list comments missing issue" 404 GET /api/issues/999/comments "not found"

# ---------- deletion rules ----------
req "delete project with open issue (forbidden)" 409 DELETE "/api/projects/$PID2" "not done"
BETA_ID=$(curl -s "$BASE/api/projects/$PID2/issues" | jq -r '.[0].id')
curl -s --max-time 10 -X PATCH -H 'Content-Type: application/json' -d '{"status":"in_progress"}' "$BASE/api/issues/$BETA_ID/status" > /dev/null
curl -s --max-time 10 -X PATCH -H 'Content-Type: application/json' -d '{"status":"done"}' "$BASE/api/issues/$BETA_ID/status" > /dev/null
req "delete project with all-done issues" 200 DELETE "/api/projects/$PID2" ''
req "delete missing project" 404 DELETE /api/projects/999 "not found"
req "create issue to delete" 201 POST "/api/projects/$PID/issues" '{"title":"Temp","priority":"low"}' '"open"'
IID2=$(curl -s "$BASE/api/projects/$PID/issues" | jq -r '.[0].id')
req "delete issue" 200 DELETE "/api/issues/$IID2" ''
req "delete missing issue" 404 DELETE /api/issues/999 "not found"

# ---------- 404 / 405 ----------
req "unknown api path" 404 GET /api/nope "not found"
req "bad id" 400 GET /api/projects/abc/issues "Invalid id"
req "method not allowed" 405 PATCH /api/projects '{"name":"x"}' "not allowed"

echo
echo "== Results: $PASS passed, $FAIL failed =="
if [ "$FAIL" -gt 0 ]; then
    printf '  - %s\n' "${FAILED_TESTS[@]}"
    exit 1
fi
echo "All API tests passed."
