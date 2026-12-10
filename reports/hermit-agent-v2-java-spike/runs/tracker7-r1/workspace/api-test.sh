#!/usr/bin/env bash
# Exercises every endpoint against a running server with curl.
# Usage: api-test.sh [BASE_URL]
# Starts its own server on a fresh database when BASE_URL is not given.
set -uo pipefail

BASE="${1:-}"
MY_SERVER=0
PID=""
WORKDIR="$(mktemp -d)"

cleanup() {
  if [ "$MY_SERVER" = "1" ] && [ -n "$PID" ]; then
    kill "$PID" 2>/dev/null || true
    wait "$PID" 2>/dev/null || true
  fi
  rm -rf "$WORKDIR"
}
trap cleanup EXIT

if [ -z "$BASE" ]; then
  PORT="${PORT:-8091}"
  export PORT
  export DB_FILE="$WORKDIR/test.db"
  JAR="${JAR:-$(cd "$(dirname "$0")" && pwd)/dist/issue-tracker.jar}"
  [ -f "$JAR" ] || { echo "missing $JAR - run build.sh first" >&2; exit 1; }
  java -jar "$JAR" > "$WORKDIR/server.log" 2>&1 &
  PID=$!
  MY_SERVER=1
  BASE="http://localhost:$PORT"
  for _ in $(seq 1 60); do
    if curl -s --max-time 2 "$BASE/api/projects" > /dev/null 2>&1; then break; fi
    sleep 0.5
  done
  curl -s --max-time 2 "$BASE/api/projects" > /dev/null 2>&1 || {
    echo "server did not start:"; cat "$WORKDIR/server.log"; exit 1; }
fi

PASS=0
FAIL=0
fail() { FAIL=$((FAIL+1)); echo "FAIL: $1"; }
pass() { PASS=$((PASS+1)); }

# check NAME METHOD PATH [JSON_BODY] EXPECTED_STATUS [JQ_FILTER EXPECTED_VALUE]
# One request per check: body and status code come from the same response.
check() {
  local name="$1" method="$2" path="$3" body="${4:-}" status="${5:-}"
  local jqf="${6:-}" jqv="${7:-}"
  local out code json
  out=$(curl -s --max-time 10 -X "$method" \
    ${body:+-H 'Content-Type: application/json' -d "$body"} \
    -w $'\n%{http_code}' "$BASE$path")
  code=${out##*$'\n'}
  json=${out%$'\n'*}
  if [ "$code" != "$status" ]; then
    fail "$name: expected HTTP $status, got $code (body: $json)"
    return
  fi
  if [ -n "$jqf" ]; then
    local got
    got=$(echo "$json" | jq -r "$jqf" 2>/dev/null)
    if [ "$got" != "$jqv" ]; then
      fail "$name: expected '$jqv' for $jqf, got '$got' (body: $json)"
      return
    fi
  fi
  pass
}

echo "== projects =="
check "create project"            POST /api/projects '{"name":"Website"}' 201 '.id' '1'
check "create project 2"          POST /api/projects '{"name":"Mobile"}' 201 '.name' 'Mobile'
check "duplicate project name"    POST /api/projects '{"name":"Website"}' 409 '.error' "a project named 'Website' already exists"
check "blank project name"        POST /api/projects '{"name":"  "}' 400 '.error' 'project name is required'
check "list projects"             GET  /api/projects '' 200 'length' '2'
check "get project"               GET  /api/projects/1 '' 200 '.name' 'Website'
check "get missing project"       GET  /api/projects/99 '' 404 '.error' 'project #99 not found'
check "rename project"            PUT  /api/projects/2 '{"name":"Mobile App"}' 200 '.name' 'Mobile App'
check "rename to duplicate"       PUT  /api/projects/2 '{"name":"Website"}' 409 '.error' "a project named 'Website' already exists"
check "rename blank"              PUT  /api/projects/2 '{"name":""}' 400 '.error' 'project name is required'

echo "== issues =="
check "create issue"              POST /api/projects/1/issues '{"title":"Login bug","description":"Users cannot log in","priority":"high"}' 201 '.title' 'Login bug'
check "create issue 2"            POST /api/projects/1/issues '{"title":"Typos","description":"Fix typos in docs"}' 201 '.priority' 'medium'
check "create issue 3"            POST /api/projects/1/issues '{"title":"Setup","description":"Initial setup","priority":"low"}' 201 '.status' 'open'
check "create without title"      POST /api/projects/1/issues '{"description":"no title"}' 400 '.error' 'title is required'
check "create blank title"        POST /api/projects/1/issues '{"title":"   "}' 400 '.error' 'title is required'
check "create bad priority"       POST /api/projects/1/issues '{"title":"x","priority":"urgent"}' 400 '.error' 'priority must be one of: low, medium, high'
check "create in missing project" POST /api/projects/99/issues '{"title":"x"}' 404 '.error' 'project #99 not found'
check "list issues"               GET  /api/projects/1/issues '' 200 'length' '3'
check "list filter status"        GET  '/api/projects/1/issues?status=open' '' 200 'length' '3'
check "list filter priority"      GET  '/api/projects/1/issues?priority=high' '' 200 '.[0].title' 'Login bug'
check "list search title"         GET  '/api/projects/1/issues?q=Login' '' 200 '.[0].title' 'Login bug'
check "list search description"   GET  '/api/projects/1/issues?q=typos%20in%20docs' '' 200 '.[0].title' 'Typos'
check "list search no match"      GET  '/api/projects/1/issues?q=zzz' '' 200 'length' '0'
check "list bad status"           GET  '/api/projects/1/issues?status=nope' '' 400 '.error' 'status must be one of: open, in_progress, done'
check "list bad priority"         GET  '/api/projects/1/issues?priority=urgent' '' 400 '.error' 'priority must be one of: low, medium, high'
check "list limit=2"              GET  '/api/projects/1/issues?limit=2' '' 200 'length' '2'
check "list offset=2"             GET  '/api/projects/1/issues?limit=2&offset=2' '' 200 '.[0].title' 'Setup'
check "list limit out of range"   GET  '/api/projects/1/issues?limit=0' '' 400 '.error' 'limit must be between 1 and 100'
check "list limit too big"        GET  '/api/projects/1/issues?limit=101' '' 400 '.error' 'limit must be between 1 and 100'
check "list negative offset"      GET  '/api/projects/1/issues?offset=-1' '' 400 '.error' 'offset must be 0 or greater'
check "list in missing project"   GET  /api/projects/99/issues '' 404 '.error' 'project #99 not found'
check "get issue"                 GET  /api/issues/1 '' 200 '.title' 'Login bug'
check "get missing issue"         GET  /api/issues/99 '' 404 '.error' 'issue #99 not found'

echo "== delete project with open issues =="
check "delete project with open issues" DELETE /api/projects/1 '' 409 '.error' 'project #1 still has 3 issue(s) that are not done'

echo "== status moves =="
check "open -> in_progress"       POST /api/issues/1/status '{"status":"in_progress"}' 200 '.status' 'in_progress'
check "in_progress -> done"       POST /api/issues/1/status '{"status":"done"}' 200 '.status' 'done'
check "done -> open rejected"     POST /api/issues/1/status '{"status":"open"}' 409 '.error' "issue #1 can't move from done to open"
check "done -> in_progress rejected" POST /api/issues/1/status '{"status":"in_progress"}' 409 '.error' "issue #1 can't move from done to in_progress"
check "open -> done rejected"     POST /api/issues/2/status '{"status":"done"}' 409 '.error' "issue #2 can't move from open to done"
check "in_progress -> open"       POST /api/issues/3/status '{"status":"in_progress"}' 200 '.status' 'in_progress'
check "back to open"              POST /api/issues/3/status '{"status":"open"}' 200 '.status' 'open'
check "same status is a no-op"    POST /api/issues/2/status '{"status":"open"}' 200 '.status' 'open'
check "bad status value"          POST /api/issues/2/status '{"status":"closed"}' 400 ".error" "status must be one of: open, in_progress, done (got 'closed')"
check "status on missing issue"   POST /api/issues/99/status '{"status":"open"}' 404 '.error' 'issue #99 not found'

echo "== update & delete issues =="
check "update issue"              PUT  /api/issues/2 '{"title":"Typos in docs","description":"Fixed","priority":"high"}' 200 '.priority' 'high'
check "update blank title"        PUT  /api/issues/2 '{"title":"  "}' 400 '.error' 'title is required'
check "update bad priority"       PUT  /api/issues/2 '{"priority":"urgent"}' 400 '.error' 'priority must be one of: low, medium, high'
check "update missing issue"      PUT  /api/issues/99 '{"title":"x"}' 404 '.error' 'issue #99 not found'
check "delete issue"              DELETE /api/issues/2 '' 200 '.deleted' '2'
check "deleted issue gone"        GET  /api/issues/2 '' 404 '.error' 'issue #2 not found'
check "delete missing issue"      DELETE /api/issues/99 '' 404 '.error' 'issue #99 not found'

echo "== comments =="
check "add comment"               POST /api/issues/1/comments '{"body":"Reproduced on staging."}' 201 '.body' 'Reproduced on staging.'
check "add comment 2"             POST /api/issues/1/comments '{"body":"Fixed in 1.1."}' 201 '.id' '2'
check "list comments"             GET  /api/issues/1/comments '' 200 'length' '2'
check "list comments order"       GET  /api/issues/1/comments '' 200 '.[1].body' 'Fixed in 1.1.'
check "empty comment"             POST /api/issues/1/comments '{"body":"  "}' 400 '.error' 'comment body is required'
check "comment on missing issue"  POST /api/issues/99/comments '{"body":"hi"}' 404 '.error' 'issue #99 not found'
check "list comments missing issue" GET /api/issues/99/comments '' 404 '.error' 'issue #99 not found'

echo "== stats =="
# issues in project 1: #1 done, #2 deleted, #3 open
check "stats"                     GET  /api/projects/1/stats '' 200 '.open' '1'
check "stats in_progress"         GET  /api/projects/1/stats '' 200 '.in_progress' '0'
check "stats done"                GET  /api/projects/1/stats '' 200 '.done' '1'
check "stats missing project"     GET  /api/projects/99/stats '' 404 '.error' 'project #99 not found'

echo "== delete projects =="
check "delete project with open issues 2" DELETE /api/projects/1 '' 409 '.error' 'project #1 still has 1 issue(s) that are not done'
check "move 3 to in_progress"     POST /api/issues/3/status '{"status":"in_progress"}' 200 '.status' 'in_progress'
check "move 3 to done"            POST /api/issues/3/status '{"status":"done"}' 200 '.status' 'done'
check "delete project now empty"  DELETE /api/projects/1 '' 200 '.deleted' '1'
check "project gone"              GET  /api/projects/1 '' 404 '.error' 'project #1 not found'
check "delete project (empty)"    DELETE /api/projects/2 '' 200 '.deleted' '2'
check "project gone 2"            GET  /api/projects/2 '' 404 '.error' 'project #2 not found'

echo "== static frontend =="
code=$(curl -s --max-time 10 -o /dev/null -w '%{http_code}' "$BASE/")
[ "$code" = "200" ] && pass || fail "GET / returned $code, expected 200"
code=$(curl -s --max-time 10 -o /dev/null -w '%{http_code}' "$BASE/vue.global.prod.js")
[ "$code" = "200" ] && pass || fail "GET /vue.global.prod.js returned $code, expected 200"
code=$(curl -s --max-time 10 -o /dev/null -w '%{http_code}' "$BASE/..%2f..%2fetc%2fpasswd")
[ "$code" = "403" ] || [ "$code" = "404" ] && pass || fail "path traversal returned $code"

echo
echo "passed: $PASS  failed: $FAIL"
[ "$FAIL" = "0" ] || exit 1
echo "API tests OK"
