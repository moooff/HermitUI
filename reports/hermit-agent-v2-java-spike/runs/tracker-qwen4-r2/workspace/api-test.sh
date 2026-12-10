#!/usr/bin/env bash
# End-to-end API test: starts the server on a fresh database, exercises every endpoint
# (including the error cases), stops the server, and exits non-zero on any mismatch.
#
#   ./api-test.sh                  # uses build/issue-tracker.jar
#   ./api-test.sh path/to/issue-tracker.jar   # test a different jar (e.g. the deployed one)
#
# The server is started on port 8123 with a throw-away database; nothing outside this
# script's temp directory is touched.
set -u

JAR=${1:-build/issue-tracker.jar}
PORT=${PORT:-8123}
BASE="http://localhost:$PORT"
WORK=$(mktemp -d /tmp/issue-api-test.XXXXXX)
DB="$WORK/test.db"
LOG="$WORK/server.log"
PID=""

PASS=0
FAIL=0
FAILURES=""

cleanup() {
  if [ -n "$PID" ] && kill -0 "$PID" 2>/dev/null; then
    kill "$PID" 2>/dev/null
    wait "$PID" 2>/dev/null
  fi
  rm -rf "$WORK"
}
trap cleanup EXIT

# ---- helpers ---------------------------------------------------------------

# req METHOD PATH [JSON-BODY] -> sets CODE and BODY
req() {
  local method=$1 path=$2 body=${3:-}
  local args=(-s --max-time 10 -o "$WORK/resp.json" -w '%{http_code}' -X "$method" "$BASE$path")
  if [ -n "$body" ]; then
    args+=(-H 'Content-Type: application/json' -d "$body")
  fi
  CODE=$(curl "${args[@]}")
  BODY=$(cat "$WORK/resp.json" 2>/dev/null || true)
}

# check NAME CONDITION [DETAIL]
check() {
  local name=$1 cond=$2 detail=${3:-}
  if [ "$cond" = 1 ]; then
    PASS=$((PASS+1))
    printf 'ok   %s\n' "$name"
  else
    FAIL=$((FAIL+1))
    FAILURES="$FAILURES\n  FAIL: $name ${detail:+($detail)}"
    printf 'FAIL %s %s\n' "$name" "${detail:+-> $detail}"
  fi
}

# expect CODE NAME EXPECTED_CODE [BODY-PATTERN]
expect() {
  local name=$1 expected=$2 pattern=${3:-}
  local detail="got status $CODE, body: $BODY"
  if [ "$CODE" != "$expected" ]; then
    check "$name" 0 "$detail"
    return
  fi
  if [ -n "$pattern" ]; then
    case "$BODY" in
      *$pattern*) check "$name" 1 ;;
      *) check "$name" 0 "$detail" ;;
    esac
    return
  fi
  check "$name" 1
}

# jget FIELD -> extracts a top-level field value from $BODY with python3
jget() {
  printf '%s' "$BODY" | python3 -c "import json,sys; d=json.load(sys.stdin); print(d['$1'])"
}

# jcheck NAME PY-EXPRESSION -> runs a python expression over $BODY (d = parsed body);
# the expression exits 0 when the expectation holds
jcheck() {
  local name=$1 expr=$2
  local rc=0
  printf '%s' "$BODY" | python3 -c "import json,sys; d=json.load(sys.stdin); $expr" || rc=1
  check "$name" $((1 - rc)) "body: $BODY"
}

# ---- start the server ------------------------------------------------------

if [ ! -f "$JAR" ]; then
  echo "jar not found: $JAR (run ./build.sh first)"
  exit 1
fi

echo "== starting the server on port $PORT (fresh database $DB) =="
PORT=$PORT DB_PATH=$DB nohup java -jar "$JAR" > "$LOG" 2>&1 &
PID=$!

up=0
for i in $(seq 1 40); do
  if curl -s --max-time 2 -o /dev/null "$BASE/api/health"; then
    up=1
    break
  fi
  sleep 0.5
done
if [ "$up" != 1 ]; then
  echo "server did not start; log:"
  cat "$LOG"
  exit 1
fi
echo "server is up (pid $PID)"
echo

# ---- health and the static frontend ---------------------------------------

req GET /api/health
expect "health" 200 '"status":"ok"'

req GET /
expect "frontend served" 200 '<title>Issue Tracker</title>'
req GET /app.js
expect "app.js served" 200 'createApp'
req GET /vue.global.prod.js
expect "vue served" 200 'vue'

# ---- projects --------------------------------------------------------------

req POST /api/projects '{"name":"Alpha"}'
expect "create project Alpha" 201 '"name":"Alpha"'
ALPHA=$(jget id)

req POST /api/projects '{"name":"Beta"}'
expect "create project Beta" 201 '"name":"Beta"'
BETA=$(jget id)

req POST /api/projects '{"name":"Alpha"}'
expect "duplicate project name -> 409" 409 'already'

req POST /api/projects '{"name":"   "}'
expect "blank project name -> 400" 400

req POST /api/projects '{"name":123}'
expect "non-string project name -> 400" 400

req POST /api/projects '{}'
expect "missing project name -> 400" 400

req GET /api/projects
expect "list projects" 200 '"name":"Alpha"'
jcheck "list projects has 2 entries" "sys.exit(0 if len(d)==2 else 1)"

req GET "/api/projects/$ALPHA"
expect "get project by id" 200 '"name":"Alpha"'

req GET "/api/projects/999999"
expect "get missing project -> 404" 404 'not_found'

req PUT "/api/projects/$ALPHA" '{"name":"Alpha renamed"}'
expect "rename project" 200 '"name":"Alpha renamed"'

req PUT "/api/projects/$BETA" '{"name":"Alpha renamed"}'
expect "rename project onto an existing name -> 409" 409 'already'

req PUT "/api/projects/$BETA" '{"name":"Beta renamed"}'
expect "rename project to a free name" 200 '"name":"Beta renamed"'

req PUT "/api/projects/$ALPHA" '{"name":""}'
expect "rename project to blank -> 400" 400

req PUT "/api/projects/999999" '{"name":"Ghost"}'
expect "rename missing project -> 404" 404 'not_found'

# ---- issues ----------------------------------------------------------------

req POST "/api/projects/$ALPHA/issues" '{"title":"First issue","description":"alpha body","priority":"high"}'
expect "create issue in Alpha" 201 '"title":"First issue"'
I1=$(jget id)
S=$(printf '%s' "$BODY" | python3 -c "import json,sys; print(json.load(sys.stdin)['status'])")
check "new issue starts open" 1 "$S"

req POST "/api/projects/$ALPHA/issues" '{"title":"Second issue","description":"beta body","priority":"low"}'
expect "create issue 2" 201 '"title":"Second issue"'
I2=$(jget id)

req POST "/api/projects/$ALPHA/issues" '{"title":"Third issue","priority":"medium"}'
expect "create issue 3 (no description)" 201 '"title":"Third issue"'
I3=$(jget id)

req POST "/api/projects/$ALPHA/issues" '{"title":"  ","priority":"medium"}'
expect "blank issue title -> 400" 400

req POST "/api/projects/$ALPHA/issues" '{"description":"no title"}'
expect "missing issue title -> 400" 400

req POST "/api/projects/$ALPHA/issues" '{"title":"Bad priority","priority":"urgent"}'
expect "bad priority -> 400" 400

req POST "/api/projects/999999/issues" '{"title":"Orphan"}'
expect "issue in missing project -> 404" 404 'not_found'

req GET "/api/projects/$ALPHA/issues"
expect "list issues of Alpha" 200 '"total":3'

req GET "/api/projects/$ALPHA/issues?status=open"
expect "filter ?status=open" 200 '"total":3'

req GET "/api/projects/$ALPHA/issues?status=done"
expect "filter ?status=done" 200 '"total":0'

req GET "/api/projects/$ALPHA/issues?status=bogus"
expect "bad ?status -> 400" 400

req GET "/api/projects/$ALPHA/issues?priority=high"
expect "filter ?priority=high" 200 '"total":1'

req GET "/api/projects/$ALPHA/issues?priority=low&status=open"
expect "filter ?priority=low&status=open" 200 '"total":1'

req GET "/api/projects/$ALPHA/issues?q=alpha"
expect "search q=alpha" 200 '"total":1'

req GET "/api/projects/$ALPHA/issues?q=BETA"
expect "search is case-insensitive (q=BETA)" 200 '"total":1'

req GET "/api/projects/$ALPHA/issues?q=nothing-here"
expect "search with no match" 200 '"total":0'

req GET "/api/projects/$ALPHA/issues?limit=2&offset=1"
expect "paging limit=2 offset=1" 200 '"total":3'
jcheck "page of 2 items returned" "sys.exit(0 if len(d['items'])==2 else 1)"
jcheck "page offset is reported" "sys.exit(0 if d['offset']==1 and d['limit']==2 else 1)"

req GET "/api/projects/$ALPHA/issues?limit=abc"
expect "non-numeric limit is ignored (defaults)" 200 '"total":3'

req GET "/api/projects/$ALPHA/issues?offset=-5"
expect "negative offset clamps to 0" 200 '"total":3'

req GET "/api/projects/999999/issues"
expect "issues of a missing project -> 404" 404 'not_found'

req GET "/api/issues/$I1"
expect "get issue by id" 200 '"id":'$I1

req GET "/api/issues/999999"
expect "get missing issue -> 404" 404 'not_found'

req PUT "/api/issues/$I1" '{"title":"First issue edited","priority":"low"}'
expect "update issue (title and priority)" 200 '"title":"First issue edited"'

req PUT "/api/issues/$I1" '{"title":""}'
expect "update issue to a blank title -> 400" 400

req PUT "/api/issues/$I1" '{"priority":"urgent"}'
expect "update issue with bad priority -> 400" 400

req PUT "/api/issues/999999" '{"title":"Ghost"}'
expect "update missing issue -> 404" 404 'not_found'

# ---- status workflow -------------------------------------------------------

req PATCH "/api/issues/$I1/status" '{"status":"in_progress"}'
expect "open -> in_progress allowed" 200 '"status":"in_progress"'

req PATCH "/api/issues/$I1/status" '{"status":"done"}'
expect "in_progress -> done allowed" 200 '"status":"done"'

req PATCH "/api/issues/$I1/status" '{"status":"open"}'
expect "done -> open rejected -> 409" 409 'cannot move'

req PATCH "/api/issues/$I2/status" '{"status":"done"}'
expect "open -> done rejected -> 409" 409 'cannot move'

req PATCH "/api/issues/$I1/status" '{"status":"bogus"}'
expect "unknown status -> 400" 400

req PATCH "/api/issues/$I1/status" '{}'
expect "status without a body field -> 400" 400

req PATCH "/api/issues/999999/status" '{"status":"in_progress"}'
expect "status change on a missing issue -> 404" 404 'not_found'

req PATCH "/api/issues/$I2/status" '{"status":"open"}'
expect "in_progress -> open allowed" 200 '"status":"open"'
req PATCH "/api/issues/$I2/status" '{"status":"open"}'
expect "same status is a no-op" 200 '"status":"open"'

# ---- stats ----------------------------------------------------------------

# I1 is done, I2 is open (moved back), I3 is open
req GET "/api/projects/$ALPHA/stats"
expect "project stats" 200 '"open":2'
jcheck "stats count every issue" "sys.exit(0 if d['total']==3 and d['done']==1 else 1)"
jcheck "stats split by status" "sys.exit(0 if d['open']==2 and d['in_progress']==0 and d['done']==1 else 1)"

req GET "/api/projects/999999/stats"
expect "stats of a missing project -> 404" 404 'not_found'

# ---- comments --------------------------------------------------------------

req POST "/api/issues/$I1/comments" '{"body":"Looks good to me","author":"alice"}'
expect "add comment" 201 '"body":"Looks good to me"'
C1=$(jget id)

req POST "/api/issues/$I1/comments" '{"body":"Second comment"}'
expect "add comment without author (defaults)" 201 '"author":"anonymous"'

req POST "/api/issues/$I1/comments" '{"body":"   "}'
expect "blank comment -> 400" 400

req POST "/api/issues/$I1/comments" '{"author":"bob"}'
expect "comment without body -> 400" 400

req POST "/api/issues/999999/comments" '{"body":"Orphan comment"}'
expect "comment on a missing issue -> 404" 404 'not_found'

req GET "/api/issues/$I1/comments"
expect "list comments" 200 '"body":"Looks good to me"'
jcheck "issue has 2 comments" "sys.exit(0 if len(d)==2 else 1)"

req GET "/api/issues/999999/comments"
expect "comments of a missing issue -> 404" 404 'not_found'

req DELETE "/api/comments/$C1"
expect "delete comment" 204

req DELETE "/api/comments/$C1"
expect "delete comment twice -> 404" 404 'not_found'

# ---- deleting projects and issues ------------------------------------------

req DELETE "/api/projects/$ALPHA"
expect "delete project with non-done issues -> 409" 409 'still has'

# finish the issues so the project can be deleted
# I1 is done, I2 and I3 are open: delete the open ones first
req DELETE "/api/issues/$I2"
expect "delete issue" 204
req DELETE "/api/issues/$I3"
expect "delete the last issue" 204

req DELETE "/api/projects/$ALPHA"
expect "delete project with only done issues" 204

req DELETE "/api/projects/$ALPHA"
expect "delete project twice -> 404" 404 'not_found'

req GET "/api/projects/$ALPHA/issues"
expect "issues of a deleted project -> 404" 404 'not_found'

# ---- malformed requests ----------------------------------------------------

req POST /api/projects 'not json'
expect "malformed JSON -> 400" 400

req GET /api/nope
expect "unknown api path -> 404" 404 'not_found'

req GET /no-such-page
expect "unknown page -> 404" 404 'not_found'

req DELETE /api/projects
expect "wrong method on a collection -> 405" 405

# ---- summary ---------------------------------------------------------------

echo
echo "== $PASS passed, $FAIL failed =="
if [ "$FAIL" != 0 ]; then
  printf '%b\n' "$FAILURES"
  exit 1
fi
exit 0
