#!/usr/bin/env bash
# End-to-end API test.
#
# Starts the server on a fresh database, exercises every endpoint (including
# the error cases), stops the server, and exits non-zero if anything mismatches.
#
#   BASE_URL  - server base URL (default http://localhost:8080)
#   PORT      - port to start the server on (default 8080)
#   JAR       - jar to run (default ./dist/issue-tracker.jar)
#   DB_FILE   - database file (default a temp file, always fresh)
#
# The server is started and stopped by this script itself.
set -uo pipefail
cd "$(dirname "$0")"

PORT="${PORT:-8080}"
BASE_URL="${BASE_URL:-http://localhost:$PORT}"
JAR="${JAR:-dist/issue-tracker.jar}"
DB_FILE="${DB_FILE:-/tmp/issue-tracker-api-test.db}"

PASS=0
FAIL=0
FAILED_NAMES=()

# ------------------------------------------------------------------ assertions

# check <name> <expected_status> <method> <path> [json_body]
check() {
  local name="$1" expected="$2" method="$3" path="$4" body="${5:-}"
  local out status
  if [[ -n "$body" ]]; then
    out=$(curl -s --max-time 15 -o /tmp/it-body -w '%{http_code}' -X "$method" \
            -H 'Content-Type: application/json' -d "$body" "$BASE_URL$path")
  else
    out=$(curl -s --max-time 15 -o /tmp/it-body -w '%{http_code}' -X "$method" "$BASE_URL$path")
  fi
  status="$out"
  local body_text; body_text=$(cat /tmp/it-body 2>/dev/null)
  if [[ "$status" == "$expected" ]]; then
    PASS=$((PASS+1))
    printf '  ok   %-52s %s\n' "$name" "$status"
  else
    FAIL=$((FAIL+1))
    FAILED_NAMES+=("$name")
    printf '  FAIL %-52s expected %s got %s body=%s\n' "$name" "$expected" "$status" "$body_text"
  fi
}

# check_text <name> <method> <path> [json_body] <substring>
#   Checks status 200 and that the raw body contains the substring.
check_text() {
  local name="$1" method="$2" path="$3" body="${4:-}" substr="$5"
  local out status
  if [[ -n "$body" ]]; then
    out=$(curl -s --max-time 15 -o /tmp/it-body -w '%{http_code}' -X "$method" \
            -H 'Content-Type: application/json' -d "$body" "$BASE_URL$path")
  else
    out=$(curl -s --max-time 15 -o /tmp/it-body -w '%{http_code}' -X "$method" "$BASE_URL$path")
  fi
  status="$out"
  local body_text; body_text=$(cat /tmp/it-body 2>/dev/null)
  if [[ "$status" == "200" && "$body_text" == *"$substr"* ]]; then
    PASS=$((PASS+1)); printf '  ok   %-52s %s\n' "$name" "$status"
  else
    FAIL=$((FAIL+1)); FAILED_NAMES+=("$name")
    printf '  FAIL %-52s status=%s (expected 200 + "%s")\n' "$name" "$status" "$substr"
  fi
}

# check_json <name> <method> <path> [json_body] <python_expr>
#   python_expr is evaluated with `body` (the parsed JSON) bound; it must print True.
check_json() {
  local name="$1" method="$2" path="$3" body="${4:-}" expr="$5"
  local out status
  if [[ -n "$body" ]]; then
    out=$(curl -s --max-time 15 -o /tmp/it-body -w '%{http_code}' -X "$method" \
            -H 'Content-Type: application/json' -d "$body" "$BASE_URL$path")
  else
    out=$(curl -s --max-time 15 -o /tmp/it-body -w '%{http_code}' -X "$method" "$BASE_URL$path")
  fi
  status="$out"
  local body_text; body_text=$(cat /tmp/it-body 2>/dev/null)
  local result
  result=$(python3 - "$body_text" "$expr" <<'PY'
import sys, json
raw = sys.argv[1]
expr = sys.argv[2]
try:
    body = json.loads(raw) if raw else None
except Exception:
    body = None
print(bool(eval(expr, {}, {"body": body})))
PY
)
  if [[ "$result" == "True" ]]; then
    PASS=$((PASS+1))
    printf '  ok   %-52s %s\n' "$name" "$status"
  else
    FAIL=$((FAIL+1))
    FAILED_NAMES+=("$name")
    printf '  FAIL %-52s %s body=%s (expr: %s)\n' "$name" "$status" "$body_text" "$expr"
  fi
}

# --------------------------------------------------------------------- server

echo "Starting server on $BASE_URL (jar: $JAR, db: $DB_FILE)"
rm -f "$DB_FILE"
export DB_FILE PORT
nohup java -jar "$JAR" > /tmp/it-server.log 2>&1 &
SERVER_PID=$!
echo "$SERVER_PID" > /tmp/it-server.pid

cleanup() {
  if [[ -n "${SERVER_PID:-}" ]] && kill -0 "$SERVER_PID" 2>/dev/null; then
    kill "$SERVER_PID" 2>/dev/null
  fi
  rm -f "$DB_FILE" /tmp/it-server.log /tmp/it-server.pid /tmp/it-body
}
trap cleanup EXIT

# Wait up to 60s for the server to answer.
ready=0
for _ in $(seq 1 60); do
  code=$(curl -s --max-time 3 -o /dev/null -w '%{http_code}' "$BASE_URL/api/projects" 2>/dev/null || echo 000)
  if [[ "$code" == "200" ]]; then ready=1; break; fi
  sleep 1
done
if [[ "$ready" != "1" ]]; then
  echo "ERROR: server did not become ready. Log:" >&2
  cat /tmp/it-server.log >&2
  exit 1
fi
echo "Server ready (pid $SERVER_PID). Running tests..."
echo

# ---------------------------------------------------------------------- tests

echo "-- Frontend --"
check_text "GET / serves the SPA" GET / '' 'id="app"'

echo "-- Projects --"
check_json "POST /api/projects creates" POST /api/projects '{"name":"Alpha"}' 'body.get("id") is not None and body.get("name")=="Alpha"'
P1=$(python3 -c 'import json,sys;print(json.load(open("/tmp/it-body"))["id"])')
check "POST duplicate project name -> 409" 409 POST /api/projects '{"name":"Alpha"}'
check "POST blank project name -> 400" 400 POST /api/projects '{"name":"  "}'
check "GET /api/projects lists" 200 GET /api/projects
check_json "GET /api/projects contains Alpha" GET /api/projects '' 'any(p.get("name")=="Alpha" for p in body)'
check "GET /api/projects/{id} one" 200 GET "/api/projects/$P1"
check "GET /api/projects/999999 -> 404" 404 GET /api/projects/999999
check_json "PUT rename project" PUT "/api/projects/$P1" '{"name":"Alpha2"}' 'body.get("name")=="Alpha2"'
check_json "POST create second project named Alpha" POST /api/projects '{"name":"Alpha"}' 'body.get("id") is not None'
P2=$(python3 -c 'import json,sys;print(json.load(open("/tmp/it-body"))["id"])')
check "PUT rename to duplicate -> 409" 409 PUT "/api/projects/$P1" '{"name":"Alpha"}'

echo "-- Issues --"
check_json "POST create issue" POST "/api/projects/$P1/issues" '{"title":"Login bug","description":"Cannot log in","priority":"high"}' 'body.get("id") is not None and body.get("status")=="open" and body.get("priority")=="high"'
I1=$(python3 -c 'import json,sys;print(json.load(open("/tmp/it-body"))["id"])')
check "POST issue without title -> 400" 400 POST "/api/projects/$P1/issues" '{"description":"no title"}'
check "POST issue bad priority -> 400" 400 POST "/api/projects/$P1/issues" '{"title":"x","priority":"urgent"}'
check "POST issue on missing project -> 404" 404 POST /api/projects/999999/issues '{"title":"x"}'
check_json "GET issue" GET "/api/issues/$I1" '' 'body.get("id")=='"$I1"' and body.get("title")=="Login bug"'
check "GET missing issue -> 404" 404 GET /api/issues/999999

# Second + third issues for filters/paging
check_json "POST create issue 2" POST "/api/projects/$P1/issues" '{"title":"Dark mode","description":"Theme","priority":"low"}' 'body.get("id") is not None'
I2=$(python3 -c 'import json,sys;print(json.load(open("/tmp/it-body"))["id"])')
check_json "POST create issue 3" POST "/api/projects/$P1/issues" '{"title":"Login timeout","description":"Slow","priority":"medium"}' 'body.get("id") is not None'
I3=$(python3 -c 'import json,sys;print(json.load(open("/tmp/it-body"))["id"])')

echo "-- Issue list filters & paging --"
check_json "GET issues all (3)" GET "/api/projects/$P1/issues" '' 'len(body)==3'
check_json "GET issues ?status=open (3)" GET "/api/projects/$P1/issues?status=open" '' 'len(body)==3 and all(i["status"]=="open" for i in body)'
check_json "GET issues ?priority=high (1)" GET "/api/projects/$P1/issues?priority=high" '' 'len(body)==1 and body[0]["priority"]=="high"'
check_json "GET issues ?q=login (2)" GET "/api/projects/$P1/issues?q=login" '' 'len(body)==2'
check_json "GET issues ?q=nonexistent (0)" GET "/api/projects/$P1/issues?q=zzzznotfound" '' 'len(body)==0'
check_json "GET issues ?limit=2 (2)" GET "/api/projects/$P1/issues?limit=2" '' 'len(body)==2'
check_json "GET issues ?limit=2&offset=2 (1)" GET "/api/projects/$P1/issues?limit=2&offset=2" '' 'len(body)==1'
check_json "GET issues ?status=open&priority=high (1)" GET "/api/projects/$P1/issues?status=open&priority=high" '' 'len(body)==1'
check "GET issues bad status -> 400" 400 GET "/api/projects/$P1/issues?status=bogus"
check "GET issues missing project -> 404" 404 GET "/api/projects/999999/issues"

echo "-- Update & status transitions --"
check_json "PUT update issue" PUT "/api/issues/$I1" '{"title":"Login bug (fixed title)","description":"updated","priority":"medium"}' 'body.get("title")=="Login bug (fixed title)" and body.get("priority")=="medium"'
check "PUT update without title -> 400" 400 PUT "/api/issues/$I1" '{"title":"  ","priority":"low"}'
check_json "PUT status open->in_progress (I1)" PUT "/api/issues/$I1/status" '{"status":"in_progress"}' 'body.get("status")=="in_progress"'
check_json "PUT status in_progress->done (I1)" PUT "/api/issues/$I1/status" '{"status":"done"}' 'body.get("status")=="done"'
check "PUT status done->open (illegal) -> 409" 409 PUT "/api/issues/$I1/status" '{"status":"open"}'
check "PUT status done->in_progress (illegal) -> 409" 409 PUT "/api/issues/$I1/status" '{"status":"in_progress"}'
check "PUT status open->done (illegal) -> 409" 409 PUT "/api/issues/$I2/status" '{"status":"done"}'
check_json "PUT status open->in_progress (I2)" PUT "/api/issues/$I2/status" '{"status":"in_progress"}' 'body.get("status")=="in_progress"'
check_json "PUT status in_progress->open (I2)" PUT "/api/issues/$I2/status" '{"status":"open"}' 'body.get("status")=="open"'
check "PUT status same (open->open) -> 409" 409 PUT "/api/issues/$I3/status" '{"status":"open"}'
check "PUT status invalid value -> 400" 400 PUT "/api/issues/$I3/status" '{"status":"bogus"}'
check "PUT status missing issue -> 404" 404 PUT /api/issues/999999/status '{"status":"open"}'

echo "-- Comments --"
check_json "POST add comment" POST "/api/issues/$I1/comments" '{"author":"alice","body":"Looking into it"}' 'body.get("id") is not None and body.get("author")=="alice" and body.get("body")=="Looking into it"'
check "POST comment without body -> 400" 400 POST "/api/issues/$I1/comments" '{"author":"alice"}'
check "POST comment on missing issue -> 404" 404 POST /api/issues/999999/comments '{"body":"x"}'
check_json "GET comments (1)" GET "/api/issues/$I1/comments" '' 'len(body)==1 and body[0]["author"]=="alice"'

echo "-- Stats --"
check_json "GET stats counts" GET "/api/projects/$P1/stats" '' 'body["counts"]["done"]==1 and body["counts"]["open"]==2'
check "GET stats missing project -> 404" 404 GET /api/projects/999999/stats

echo "-- Deletion & project cleanup --"
check "DELETE issue" 200 DELETE "/api/issues/$I3"
check "DELETE missing issue -> 404" 404 DELETE /api/issues/999999
check "DELETE project with open issues -> 409" 409 DELETE "/api/projects/$P1"
# Finish the remaining issues so the project can be deleted.
check "PUT I2 -> in_progress" 200 PUT "/api/issues/$I2/status" '{"status":"in_progress"}'
check "PUT I2 -> done" 200 PUT "/api/issues/$I2/status" '{"status":"done"}'
check "DELETE project now empty of open issues" 200 DELETE "/api/projects/$P1"
check "GET deleted project -> 404" 404 GET "/api/projects/$P1"
check "GET issues of deleted project -> 404" 404 GET "/api/projects/$P1/issues"

echo "-- Malformed request --"
check "POST invalid JSON -> 400" 400 POST /api/projects 'not-json{{'

# ------------------------------------------------------------------ summary

echo
echo "==================== RESULTS ===================="
echo "Passed: $PASS"
echo "Failed: $FAIL"
if [[ "$FAIL" -gt 0 ]]; then
  echo "Failing checks:"
  for n in "${FAILED_NAMES[@]}"; do echo "  - $n"; done
  echo
  echo "SERVER LOG (tail):"
  tail -20 /tmp/it-server.log
  exit 1
fi
echo "All API checks passed."
exit 0
