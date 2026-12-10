#!/usr/bin/env bash
# Start the server, exercise every endpoint, check the answers and the
# static page, then stop the server. Fails on any mismatch.
set -uo pipefail
cd "$(dirname "$0")"

BASE="http://localhost:8080"
FAILURES=0
SERVER_PID=""

pass() { echo "PASS: $1" >&2; }
fail() { echo "FAIL: $1" >&2; FAILURES=$((FAILURES + 1)); }

# check <description> <expected> <actual>
check() {
  if [ "$2" = "$3" ]; then pass "$1"; else fail "$1 (expected [$2], got [$3])"; fi
}

# status <description> <expected code> <curl args...>
status() {
  local desc="$1" expected="$2"; shift 2
  check "$desc" "$expected" "$(curl -s -o /dev/null -w '%{http_code}' "$@")"
}

# request <description> <expected code> -o file <curl args...>
# captures the status code and the body in one request
request() {
  local desc="$1" expected="$2"; shift 2
  local body code
  body=$(curl -s -w '\n%{http_code}' "$@")
  code=$(echo "$body" | tail -1)
  body=$(echo "$body" | sed '$d')
  check "$desc" "$expected" "$code"
  echo "$body"
}

cleanup() {
  if [ -n "$SERVER_PID" ] && kill -0 "$SERVER_PID" 2>/dev/null; then
    kill "$SERVER_PID" 2>/dev/null
    wait "$SERVER_PID" 2>/dev/null
  fi
}
trap cleanup EXIT

# --- build and start -------------------------------------------------------
rm -f todos.db
mkdir -p build
javac -d build -cp /usr/share/java/sqlite-jdbc.jar src/TodoApp.java

java -cp build:/usr/share/java/sqlite-jdbc.jar TodoApp > server.log 2>&1 &
SERVER_PID=$!

# wait for the server to come up
up=0
for _ in $(seq 1 50); do
  if curl -s -o /dev/null "$BASE/api/todos"; then up=1; break; fi
  sleep 0.2
done
if [ "$up" -ne 1 ]; then
  echo "server did not start; log:"; cat server.log; exit 1
fi

# --- static page -----------------------------------------------------------
page=$(curl -s "$BASE/")
check "static page served" "Todos" "$(echo "$page" | grep -o '<title>Todos</title>' | head -1 | sed 's/<[^>]*>//g')"
check "static page uses local Vue" "1" "$(echo "$page" | grep -c 'vue.global.prod.js')"
status "vue.js served" 200 "$BASE/vue.global.prod.js"
status "missing static file is 404" 404 "$BASE/nope.js"

# --- API: list (empty) -----------------------------------------------------
check "empty list" "[]" "$(curl -s "$BASE/api/todos")"

# --- API: create -----------------------------------------------------------
created=$(request "create returns 201" 201 -X POST "$BASE/api/todos" \
  -H 'Content-Type: application/json' -d '{"title":"Buy milk"}')
id1=$(echo "$created" | jq -r '.id')
check "created id is a number" "true" "$(echo "$id1" | jq 'type == "number"')"
check "created title" "Buy milk" "$(echo "$created" | jq -r '.title')"
check "created done is false" "false" "$(echo "$created" | jq '.done')"

created2=$(request "create second returns 201" 201 -X POST "$BASE/api/todos" \
  -H 'Content-Type: application/json' -d '{"title":"Walk the dog"}')
id2=$(echo "$created2" | jq -r '.id')

status "create without title is 400" 400 -X POST "$BASE/api/todos" \
  -H 'Content-Type: application/json' -d '{}'

# --- API: list (two items) -------------------------------------------------
list=$(curl -s "$BASE/api/todos")
check "list has two todos" "2" "$(echo "$list" | jq 'length')"
check "list titles" "Buy milk,Walk the dog" "$(echo "$list" | jq -r '[.[].title] | join(",")')"

# --- API: toggle ------------------------------------------------------------
toggled=$(request "toggle returns 200" 200 -X PUT "$BASE/api/todos/$id1")
check "toggled done is true" "true" "$(echo "$toggled" | jq '.done')"
check "toggled title unchanged" "Buy milk" "$(echo "$toggled" | jq -r '.title')"
status "toggle unknown id is 404" 404 -X PUT "$BASE/api/todos/999"

# --- API: delete ------------------------------------------------------------
status "delete returns 204" 204 -X DELETE "$BASE/api/todos/$id2"
status "delete unknown id is 404" 404 -X DELETE "$BASE/api/todos/999"

# --- final state -----------------------------------------------------------
final=$(curl -s "$BASE/api/todos")
check "final list has one todo" "1" "$(echo "$final" | jq 'length')"
check "final todo is the toggled one" "Buy milk" "$(echo "$final" | jq -r '.[0].title')"
check "final todo is done" "true" "$(echo "$final" | jq '.[0].done')"

# --- report -----------------------------------------------------------------
if [ "$FAILURES" -gt 0 ]; then
  echo "FAILED: $FAILURES check(s) failed"
  exit 1
fi
echo "ALL TESTS PASSED"
