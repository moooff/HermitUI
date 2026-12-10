#!/usr/bin/env bash
# Test suite: starts the server, exercises every endpoint with curl,
# checks the answers and the static page, stops the server.
# Exits non-zero if any check fails.
set -uo pipefail
cd "$(dirname "$0")"

PORT="${PORT:-8080}"
BASE="http://localhost:$PORT"
FAILURES=0

pass() { echo "PASS: $1"; }
fail() { echo "FAIL: $1"; FAILURES=$((FAILURES + 1)); }
check() { # name expected actual
  if [ "$2" = "$3" ]; then pass "$1"; else fail "$1 (expected [$2], got [$3])"; fi
}

# Fresh database, recompile, make sure Vue is available locally.
rm -f todos.db
javac -cp /usr/share/java/sqlite-jdbc.jar -d out src/TodoServer.java
[ -f static/vue.global.prod.js ] || cp /usr/share/javascript/vue/vue.global.prod.js static/

# Start the server in the background.
nohup java -cp out:/usr/share/java/sqlite-jdbc.jar TodoServer "$PORT" \
    > server.log 2>&1 &
echo $! > server.pid
trap 'kill "$(cat server.pid)" 2>/dev/null; rm -f server.pid' EXIT

# Wait until it answers.
ready=0
for _ in $(seq 1 50); do
  if curl -s -o /dev/null "$BASE/api/todos"; then ready=1; break; fi
  sleep 0.2
done
if [ "$ready" -ne 1 ]; then
  echo "FAIL: server did not start (see server.log)"; exit 1
fi

# --- GET: empty list ---
resp=$(curl -s -w $'\n%{http_code}' "$BASE/api/todos")
code=${resp##*$'\n'}; body=${resp%$'\n'*}
check "GET /api/todos status" "200" "$code"
check "GET /api/todos empty body" "[]" "$(echo "$body" | jq -c .)"

# --- POST: create ---
resp=$(curl -s -w $'\n%{http_code}' -X POST -H 'Content-Type: application/json' \
    -d '{"title":"Buy milk"}' "$BASE/api/todos")
code=${resp##*$'\n'}; body=${resp%$'\n'*}
check "POST /api/todos status" "201" "$code"
check "POST title" "Buy milk" "$(echo "$body" | jq -r '.title')"
check "POST done flag" "false" "$(echo "$body" | jq -r '.done')"
ID1=$(echo "$body" | jq -r '.id')

# --- POST: missing title is rejected ---
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST \
    -H 'Content-Type: application/json' -d '{}' "$BASE/api/todos")
check "POST without title status" "400" "$code"

# --- POST: special characters survive JSON escaping ---
resp=$(curl -s -X POST -H 'Content-Type: application/json' \
    -d '{"title":"Say \"hi\"\nnow"}' "$BASE/api/todos")
check "POST escaped title" $'Say "hi"\nnow' "$(echo "$resp" | jq -r '.title')"
ID2=$(echo "$resp" | jq -r '.id')

# --- GET: list now has two todos ---
body=$(curl -s "$BASE/api/todos")
check "GET list count" "2" "$(echo "$body" | jq 'length')"
check "GET first title" "Buy milk" "$(echo "$body" | jq -r '.[0].title')"

# --- PUT: toggle done on/off ---
body=$(curl -s -X PUT "$BASE/api/todos/$ID1")
check "PUT toggle on" "true" "$(echo "$body" | jq -r '.done')"
body=$(curl -s -X PUT "$BASE/api/todos/$ID1")
check "PUT toggle off" "false" "$(echo "$body" | jq -r '.done')"

# --- PUT: unknown id ---
code=$(curl -s -o /dev/null -w '%{http_code}' -X PUT "$BASE/api/todos/99999")
check "PUT unknown id status" "404" "$code"

# --- DELETE ---
code=$(curl -s -o /dev/null -w '%{http_code}' -X DELETE "$BASE/api/todos/$ID1")
check "DELETE status" "204" "$code"
code=$(curl -s -o /dev/null -w '%{http_code}' -X DELETE "$BASE/api/todos/$ID2")
check "DELETE second todo status" "204" "$code"
code=$(curl -s -o /dev/null -w '%{http_code}' -X DELETE "$BASE/api/todos/99999")
check "DELETE unknown id status" "404" "$code"

# --- GET: list empty again ---
body=$(curl -s "$BASE/api/todos")
check "GET list empty again" "[]" "$(echo "$body" | jq -c .)"

# --- Static page ---
resp=$(curl -s -w $'\n%{http_code}' "$BASE/")
code=${resp##*$'\n'}; body=${resp%$'\n'*}
check "GET / status" "200" "$code"
echo "$body" | grep -q '<title>Todos</title>' \
    && pass "GET / contains page title" || fail "GET / contains page title"
echo "$body" | grep -q 'vue.global.prod.js' \
    && pass "GET / references local Vue" || fail "GET / references local Vue"
code=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/vue.global.prod.js")
check "GET /vue.global.prod.js status" "200" "$code"

# --- Cleanup and result ---
kill "$(cat server.pid)" 2>/dev/null
rm -f server.pid todos.db
trap - EXIT

if [ "$FAILURES" -gt 0 ]; then
  echo "RESULT: $FAILURES check(s) FAILED"
  exit 1
fi
echo "RESULT: all checks passed"
