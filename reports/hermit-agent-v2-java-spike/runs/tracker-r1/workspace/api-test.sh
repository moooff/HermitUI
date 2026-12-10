#!/usr/bin/env bash
# Exercises every endpoint against a running server on $PORT with a fresh database.
# Usage: PORT=<port> DB=<file> [java -jar ...] -- the server must already be running,
# OR pass a command: api-test.sh --port 8090 --db /tmp/x.db -- <command to start server>
#
# Simpler contract used by build.sh and the bundle check:
#   PORT=8090 DB=/tmp/fresh.db ./api-test.sh "java -jar issue-tracker.jar"
# It starts the given command, waits for it, tests, then kills it. Fails on any mismatch.

set -u

if [ "$1" = "--port" ]; then
  PORT="$2"; shift 2
fi
if [ "$1" = "--db" ]; then
  DB="$2"; shift 2
fi
if [ "$1" = "--" ]; then shift; fi
export PORT="${PORT:-8090}"
export DB="${DB:-/tmp/it-test.db}"
BASE="http://localhost:$PORT"

FAIL=0
pass() { echo "ok   - $1"; }
fail() { echo "FAIL - $1"; FAIL=1; }

# check <name> <method> <url> <expected-status> [json-body]
check() {
  local name="$1" method="$2" url="$3" want="$4" body="${5:-}"
  local args=(-s -o /tmp/it-body -w '%{http_code}' -X "$method")
  [ -n "$body" ] && args+=(-H 'Content-Type: application/json' -d "$body")
  local got
  got=$(curl "${args[@]}" "$BASE$url")
  if [ "$got" = "$want" ]; then
    pass "$name ($method $url -> $got)"
  else
    fail "$name: expected $want got $got; body: $(cat /tmp/it-body)"
  fi
}

# check_body <name> <method> <url> <expected-status> <jq-expr> <expected-value> [json-body]
check_body() {
  local name="$1" method="$2" url="$3" want="$4" expr="$5" wantv="$6" body="${7:-}"
  local args=(-s -o /tmp/it-body -w '%{http_code}' -X "$method")
  [ -n "$body" ] && args+=(-H 'Content-Type: application/json' -d "$body")
  local got
  got=$(curl "${args[@]}" "$BASE$url")
  local val
  val=$(jq -r "$expr" /tmp/it-body 2>/dev/null)
  if [ "$got" = "$want" ] && [ "$val" = "$wantv" ]; then
    pass "$name ($method $url -> $got, $expr=$val)"
  else
    fail "$name: expected status $want and $expr=$wantv, got status $got val '$val'; body: $(cat /tmp/it-body)"
  fi
}

# --- start server ---
rm -f "$DB"
echo "Starting server: $* (PORT=$PORT DB=$DB)"
"$@" >/tmp/it-server.log 2>&1 &
SRV=$!
for i in $(seq 1 60); do
  if curl -s -o /dev/null "$BASE/api/projects"; then break; fi
  sleep 1
  if [ "$i" = 60 ]; then fail "server did not start"; cat /tmp/it-server.log; exit 1; fi
done

# --- projects ---
check_body "create project 1" POST /api/projects 201 '.id' '1' '{"name":"Alpha"}'
check_body "create project 2" POST /api/projects 201 '.id' '2' '{"name":"Gamma"}'
check_body "list projects" GET /api/projects 200 '.projects|length' '2'
check_body "get project" GET /api/projects/1 200 '.name' 'Alpha'
check "create duplicate project" POST /api/projects 409 '{"name":"Alpha"}'
check "create project blank name" POST /api/projects 400 '{"name":"  "}'
check "rename to duplicate name" PUT /api/projects/2 409 '{"name":"Alpha"}'
check_body "rename project" PUT /api/projects/1 200 '.name' 'Beta' '{"name":"Beta"}'
check_body "rename idempotent" PUT /api/projects/1 200 '.name' 'Beta' '{"name":"Beta"}'
check "rename blank" PUT /api/projects/1 400 '{"name":"  "}'
check "get missing project" GET /api/projects/999 404

# --- issues ---
check_body "create issue" POST /api/projects/1/issues 201 '.status' 'open' '{"title":"First","description":"d1","priority":"high"}'
check_body "create issue 2" POST /api/projects/1/issues 201 '.id' '2' '{"title":"Second bug","description":"d2","priority":"low"}'
check_body "create issue 3" POST /api/projects/1/issues 201 '.id' '3' '{"title":"Third","description":"d3","priority":"medium"}'
check "create issue no title" POST /api/projects/1/issues 400 '{"description":"x","priority":"low"}'
check "create issue bad priority" POST /api/projects/1/issues 400 '{"title":"x","priority":"urgent"}'
check "create issue on missing project" POST /api/projects/999/issues 404 '{"title":"x","priority":"low"}'

# --- list + filters + paging ---
check_body "list all issues" GET /api/projects/1/issues 200 '.total' '3'
check_body "filter status=open" GET /api/projects/1/issues?status=open 200 '.total' '3'
check_body "filter priority=low" GET /api/projects/1/issues?priority=low 200 '.total' '1'
check_body "search q=bug" GET '/api/projects/1/issues?q=bug' 200 '.total' '1'
check_body "search q=d3" GET '/api/projects/1/issues?q=d3' 200 '.total' '1'
check_body "paging limit=2 offset=0" GET '/api/projects/1/issues?limit=2&offset=0' 200 '.total' '3'
check_body "paging limit=2 offset=2" GET '/api/projects/1/issues?limit=2&offset=2' 200 '.issues|length' '1'
check "bad status filter" GET '/api/projects/1/issues?status=bogus' 400
check "bad priority filter" GET '/api/projects/1/issues?priority=bogus' 400

# --- update issue ---
check_body "update issue" PUT /api/issues/1 200 '.title' 'First (edited)' '{"title":"First (edited)","description":"d1b","priority":"medium"}'
check "update issue no title" PUT /api/issues/1 400 '{"description":"x","priority":"low"}'
check "update issue bad priority" PUT /api/issues/1 400 '{"title":"x","priority":"nope"}'
check "update missing issue" PUT /api/issues/999 404 '{"title":"x","priority":"low"}'

# --- status transitions ---
check_body "open->in_progress" PATCH /api/issues/1/status 200 '.status' 'in_progress' '{"status":"in_progress"}'
check_body "in_progress->done" PATCH /api/issues/1/status 200 '.status' 'done' '{"status":"done"}'
check "done->open rejected" PATCH /api/issues/1/status 409 '{"status":"open"}'
check "done->in_progress rejected" PATCH /api/issues/1/status 409 '{"status":"in_progress"}'
check_body "open->done rejected" PATCH /api/issues/2/status 409 '.error' 'Cannot move issue from '"'"'open'"'"' to '"'"'done'"'"'' '{"status":"done"}'
check_body "open->in_progress (issue2)" PATCH /api/issues/2/status 200 '.status' 'in_progress' '{"status":"in_progress"}'
check_body "in_progress->open allowed" PATCH /api/issues/2/status 200 '.status' 'open' '{"status":"open"}'
check "bad status value" PATCH /api/issues/3/status 400 '{"status":"nope"}'
check "status on missing issue" PATCH /api/issues/999/status 404 '{"status":"done"}'

# --- stats ---
check_body "stats after moves" GET /api/projects/1/stats 200 '.open' '2'
check_body "stats in_progress" GET /api/projects/1/stats 200 '.in_progress' '0'
check_body "stats done" GET /api/projects/1/stats 200 '.done' '1'
check "stats missing project" GET /api/projects/999/stats 404

# --- comments ---
check_body "add comment" POST /api/issues/2/comments 201 '.body' 'hello' '{"body":"hello"}'
check_body "add comment 2" POST /api/issues/2/comments 201 '.id' '2' '{"body":"world"}'
check_body "list comments" GET /api/issues/2/comments 200 '.comments|length' '2'
check "comment blank body" POST /api/issues/2/comments 400 '{"body":"  "}'
check "comment on missing issue" POST /api/issues/999/comments 404 '{"body":"x"}'
check "list comments missing issue" GET /api/issues/999/comments 404

# --- delete issue ---
check "delete issue" DELETE /api/issues/3 200
check "delete issue again" DELETE /api/issues/3 404
check_body "issue gone from list" GET /api/projects/1/issues 200 '.total' '2'

# --- delete project rules ---
check "delete project with open issues" DELETE /api/projects/1 409
# finish the remaining issues (1 is already done) so deletion is allowed
check_body "move issue2 to in_progress" PATCH /api/issues/2/status 200 '.status' 'in_progress' '{"status":"in_progress"}'
check_body "move issue2 to done" PATCH /api/issues/2/status 200 '.status' 'done' '{"status":"done"}'
check "delete project all done" DELETE /api/projects/1 200
check "deleted project gone" GET /api/projects/1 404
check "delete project 2 (no issues)" DELETE /api/projects/2 200
check_body "projects empty" GET /api/projects 200 '.projects|length' '0'

# --- stop server ---
kill "$SRV" 2>/dev/null
wait "$SRV" 2>/dev/null

echo
if [ "$FAIL" = 0 ]; then echo "ALL TESTS PASSED"; else echo "SOME TESTS FAILED"; exit 1; fi
