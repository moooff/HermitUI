#!/usr/bin/env bash
# End-to-end API test: starts the server on a fresh database, exercises every
# endpoint (including error cases), and fails on any mismatch.
#
# Usage:
#   ./api-test.sh                    # test the local dist/issue-tracker.jar
#   API_JAR=/path/to.jar ./api-test.sh
set -uo pipefail
cd "$(dirname "$0")"

PORT="${PORT:-8099}"
DB_FILE="$(mktemp -u /tmp/issue-tracker-test-XXXXXX).db"
BASE="http://localhost:$PORT"
API_JAR="${API_JAR:-dist/issue-tracker.jar}"
PASS=0
FAIL=0
SERVER_PID=""

cleanup() {
  [ -n "$SERVER_PID" ] && kill -9 "$SERVER_PID" 2>/dev/null
  for p in $(ps -eo pid,args | grep -E 'issue-tracker\.jar' | grep -v grep | awk '{print $1}'); do
    kill -9 "$p" 2>/dev/null
  done
  rm -f "$DB_FILE"
}
trap cleanup EXIT

# request METHOD PATH [JSON_BODY] -> "STATUS|BODY"   (curl --max-time 10)
request() {
  local method="$1" path="$2" body="${3:-}"
  if [ -n "$body" ]; then
    curl -s --max-time 10 -o /tmp/api-body -w '%{http_code}' -X "$method" \
      -H 'Content-Type: application/json' -d "$body" "$BASE$path" > /tmp/api-code
  else
    curl -s --max-time 10 -o /tmp/api-body -w '%{http_code}' -X "$method" "$BASE$path" > /tmp/api-code
  fi
  local code
  code="$(cat /tmp/api-code 2>/dev/null || echo 000)"
  echo "$code|$(cat /tmp/api-body 2>/dev/null)"
}

# validate BODY 'key=value;key=value'  -> 0 if JSON body contains every key=value.
# The spec is matched as a substring of the serialised body, so it works for
# nested objects (e.g. error messages) and is tolerant of key ordering.
validate() {
  printf '%s' "$1" | KV="$2" python3 -c '
import sys, json, os
kv = os.environ.get("KV", "")
body = sys.stdin.read()
if not body.strip():
    sys.exit(1)
try:
    d = json.loads(body)
except Exception:
    sys.exit(1)
def walk(o):
    if isinstance(o, dict):
        for k, v in o.items():
            yield k, v
            if isinstance(v, (dict, list)):
                yield from walk(v)
    elif isinstance(o, list):
        for it in o:
            yield from walk(it)
vals = {}
for k, v in walk(d):
    if k not in vals:
        vals[k] = v
ok = True
for pair in kv.split(";"):
    if not pair:
        continue
    k, _, v = pair.partition("=")
    if k not in vals:
        ok = False
        break
    if v != "" and v not in str(vals[k]):
        ok = False
        break
sys.exit(0 if ok else 1)
'
}

# check NAME WANT_STATUS WANT_JSON_SPEC METHOD PATH [BODY]
# WANT_JSON_SPEC is "key=value;key=value" (or empty for no body check).
check() {
  local name="$1" want_status="$2" want_spec="$3" method="$4" path="$5" body="${6:-}"
  local out status body
  out="$(request "$method" "$path" "$body")"
  status="${out%%|*}"
  body="${out#*|}"
  local spec_ok="yes"
  if [ -n "$want_spec" ] && ! validate "$body" "$want_spec"; then spec_ok="no"; fi
  if [ "$status" = "$want_status" ] && [ "$spec_ok" = "yes" ]; then
    echo "PASS  $name"; PASS=$((PASS+1))
  else
    echo "FAIL  $name"
    echo "      expected status=$want_status spec='$want_spec'"
    echo "      got      status=$status body=$(printf '%s' "$body" | head -c 300)"
    FAIL=$((FAIL+1))
  fi
}

# check_text NAME WANT_STATUS WANT_SUBSTRING METHOD PATH [BODY]
# Like check, but matches a plain substring in the body (for HTML/JS, not JSON).
check_text() {
  local name="$1" want_status="$2" want_sub="$3" method="$4" path="$5" body="${6:-}"
  local out status body
  out="$(request "$method" "$path" "$body")"
  status="${out%%|*}"
  body="${out#*|}"
  local sub_ok="yes"
  if [ -n "$want_sub" ]; then
    case "$body" in *"$want_sub"*) : ;; *) sub_ok="no" ;; esac
  fi
  if [ "$status" = "$want_status" ] && [ "$sub_ok" = "yes" ]; then
    echo "PASS  $name"; PASS=$((PASS+1))
  else
    echo "FAIL  $name"
    echo "      expected status=$want_status substring='$want_sub'"
    echo "      got      status=$status body=$(printf '%s' "$body" | head -c 300)"
    FAIL=$((FAIL+1))
  fi
}

# field JSON NAME -> value of NAME on the first object (top-level or first array element)
field() {
  # $1 is "STATUS|BODY"; strip the status prefix, parse the JSON body.
  printf '%s' "${1#*|}" | python3 -c '
import sys, json
k = sys.argv[1]
try:
    d = json.load(sys.stdin)
except Exception:
    print(""); sys.exit(0)
def find(o, key):
    if isinstance(o, dict) and key in o: return o[key]
    if isinstance(o, list):
        for it in o:
            v = find(it, key)
            if v is not None: return v
    return None
v = find(d, k)
print("" if v is None else v)' "$2"
}

echo "== Starting server (jar: $API_JAR) on port $PORT, fresh db $DB_FILE"
if [ ! -f "$API_JAR" ]; then
  echo "$API_JAR missing; run ./build.sh first"; exit 1
fi

# Kill any leftover server on this port so we always bind a fresh one.
for p in $(ps -eo pid,args | grep -E 'issue-tracker\.jar' | grep -v grep | awk '{print $1}'); do
  kill -9 "$p" 2>/dev/null
done
sleep 1

DIR="$(cd "$(dirname "$API_JAR")" && pwd)"
JARNAME="$(basename "$API_JAR")"
ORIG_PWD="$(pwd)"
cd "$DIR"
PORT="$PORT" DB_FILE="$DB_FILE" nohup java -jar "$JARNAME" > server.log 2>&1 &
SERVER_PID=$!
cd "$ORIG_PWD"

ok=""
for _ in $(seq 1 60); do
  if curl -s --max-time 2 -o /dev/null "$BASE/api/projects"; then ok=1; break; fi
  sleep 1
done
if [ -z "$ok" ]; then
  echo "server did not start; log:"; cat "$DIR/server.log"; exit 1
fi

# ---------- projects ----------
check "create project"            201 'name=demo'        POST /api/projects '{"name":"demo"}'
check "create project no name"    400 'error=name is required' POST /api/projects '{}'
check "duplicate project name"    409 'error=already exists'   POST /api/projects '{"name":"demo"}'
check "list projects"             200 'name=demo'        GET  /api/projects
PID="$(field "$(request GET /api/projects)" id)"
check "get project"               200 "id=$PID"          GET  "/api/projects/$PID"
check "rename project"            200 'name=demo2'       PATCH "/api/projects/$PID" '{"name":"demo2"}'
check "rename to empty name"      400 'error=name is required' PATCH "/api/projects/$PID" '{"name":"  "}'
check "get missing project"       404 'error=project not found' GET /api/projects/99999

# ---------- issues ----------
check "create issue"              201 'title=first'      POST "/api/projects/$PID/issues" '{"title":"first","description":"d1","priority":"high"}'
IID="$(field "$(request GET "/api/projects/$PID/issues")" id)"
check "create issue no title"     400 'error=title is required' POST "/api/projects/$PID/issues" '{"description":"x"}'
check "create issue bad priority" 400 'error=priority must be' POST "/api/projects/$PID/issues" '{"title":"t","priority":"urgent"}'
check "create issue missing project" 404 'error=project not found' POST /api/projects/99999/issues '{"title":"t"}'

check "create second issue"       201 'title=second'     POST "/api/projects/$PID/issues" '{"title":"second","description":"d2","priority":"low"}'
IID2="$(field "$(request GET "/api/projects/$PID/issues?limit=1&offset=1")" id)"

check "list issues"               200 'title=first'      GET "/api/projects/$PID/issues"
check "list filter status=open"   200 'title=first'      GET "/api/projects/$PID/issues?status=open"
check_text "list filter status=done"   200 '[]'            GET "/api/projects/$PID/issues?status=done"
check "list filter priority=high" 200 'title=first'      GET "/api/projects/$PID/issues?priority=high"
check "list search q"             200 'title=second'     GET "/api/projects/$PID/issues?q=d2"
check "list bad status filter"    400 'error=status must be'   GET "/api/projects/$PID/issues?status=bogus"
check "list bad priority filter"  400 'error=priority must be' GET "/api/projects/$PID/issues?priority=bogus"
check "list paging limit=1"       200 'title=first'      GET "/api/projects/$PID/issues?limit=1"
check "list paging offset=1"      200 'title=second'     GET "/api/projects/$PID/issues?offset=1"

# ---------- issue update / status / delete ----------
check "get issue"                 200 "id=$IID"          GET "/api/issues/$IID"
check "update issue"              200 'title=first-v2'   PATCH "/api/issues/$IID" '{"title":"first-v2","priority":"low"}'
check "update issue empty title"  400 'error=title is required' PATCH "/api/issues/$IID" '{"title":"  "}'
check "update missing issue"      404 'error=issue not found'   PATCH /api/issues/99999 '{"title":"x"}'

check "status open->in_progress"  200 'status=in_progress' PATCH "/api/issues/$IID/status" '{"status":"in_progress"}'
check "status in_progress->done"  200 'status=done'       PATCH "/api/issues/$IID/status" '{"status":"done"}'
check "status done->open rejected" 409 'error=cannot move'         PATCH "/api/issues/$IID/status" '{"status":"open"}'
check "status done->in_progress rejected" 409 'error=cannot move'  PATCH "/api/issues/$IID/status" '{"status":"in_progress"}'
check "status same rejected"      409 'error=cannot move'         PATCH "/api/issues/$IID/status" '{"status":"done"}'
check "status bogus rejected"     400 'error=status must be'      PATCH "/api/issues/$IID/status" '{"status":"bogus"}'
check "status missing issue"      404 'error=issue not found'     PATCH /api/issues/99999/status '{"status":"open"}'

# in_progress -> open (allowed) using the second issue
check "status open->in_progress (2nd)" 200 'status=in_progress' PATCH "/api/issues/$IID2/status" '{"status":"in_progress"}'
check "status in_progress->open" 200 'status=open' PATCH "/api/issues/$IID2/status" '{"status":"open"}'

# ---------- comments ----------
check "add comment"               201 'body=hello'       POST "/api/issues/$IID/comments" '{"body":"hello"}'
check "add empty comment"         400 'error=body is required'  POST "/api/issues/$IID/comments" '{"body":"  "}'
check "list comments"             200 'body=hello'       GET  "/api/issues/$IID/comments"
check "comments on missing issue" 404 'error=issue not found'  GET  /api/issues/99999/comments

# ---------- stats ----------
check "stats shape"               200 'open=1'           GET "/api/projects/$PID/stats"
check "stats missing project"     404 'error=project not found' GET /api/projects/99999/stats

# ---------- delete rules ----------
check "delete project with open issues" 409 'error=not done'    DELETE "/api/projects/$PID"
check "delete issue"              200 "deleted=$IID2"   DELETE "/api/issues/$IID2"
# now only $IID remains, status done -> project delete allowed
check "delete project with only done issues" 200 'deleted=' DELETE "/api/projects/$PID"
check "get deleted project"       404 'error=project not found' GET "/api/projects/$PID"
check "delete missing issue"      404 'error=issue not found'   DELETE /api/issues/99999

# ---------- static frontend ----------
check_text "frontend served"       200 '<title>Issue Tracker</title>' GET /
check_text "vue served"            200 'Vue'                GET /vue.global.prod.js

echo
echo "== Results: $PASS passed, $FAIL failed"
if [ "$FAIL" -gt 0 ]; then exit 1; fi
echo "ALL TESTS PASSED"
