#!/usr/bin/env bash
# Start the server, exercise every endpoint with curl, check the answers
# and the static page, then stop the server. Fails (exit 1) on any mismatch.
set -uo pipefail
cd "$(dirname "$0")"

PORT="${PORT:-8080}"
BASE="http://localhost:$PORT"
FAIL=0

check() { # name, expected, actual
    if [ "$2" = "$3" ]; then
        echo "ok   $1"
    else
        echo "FAIL $1 (expected: $2, got: $3)"
        FAIL=1
    fi
}

# --- start the server -------------------------------------------------
if [ -f server.pid ] && kill -0 "$(cat server.pid)" 2>/dev/null; then
    kill "$(cat server.pid)" || true
    sleep 0.5
fi
rm -f todos.db

./run.sh || { echo "FAIL server did not start"; exit 1; }

# --- static page -------------------------------------------------------
code=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/")
check "GET / returns 200" 200 "$code"

page=$(curl -s "$BASE/")
if echo "$page" | grep -q 'id="app"'; then
    echo "ok   page contains the Vue app root"
else
    echo "FAIL page contains the Vue app root"
    FAIL=1
fi
if echo "$page" | grep -q 'vue.global.prod.js'; then
    echo "ok   page references the local Vue file (no CDN)"
else
    echo "FAIL page references the local Vue file (no CDN)"
    FAIL=1
fi

code=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/vue.global.prod.js")
check "GET /vue.global.prod.js returns 200" 200 "$code"

# --- API ----------------------------------------------------------------
body=$(curl -s "$BASE/api/todos")
check "initial list is empty" "[]" "$body"

# create
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST \
    -H 'Content-Type: application/json' -d '{"title":"Buy milk"}' \
    "$BASE/api/todos")
check "POST returns 201" 201 "$code"

created=$(curl -s -X POST -H 'Content-Type: application/json' \
    -d '{"title":"Walk the dog"}' "$BASE/api/todos")
id=$(echo "$created" | jq -r '.id')
check "created id is a number" "number" "$(echo "$created" | jq -r '.id | type')"
check "created title round-trips" "Walk the dog" "$(echo "$created" | jq -r '.title')"
check "created done is false" "false" "$(echo "$created" | jq -r '.done')"

# title with special characters round-trips
quoted=$(curl -s -X POST -H 'Content-Type: application/json' \
    -d '{"title":"Say \"hi\" and \\ bye"}' "$BASE/api/todos")
check "escaped title round-trips" 'Say "hi" and \ bye' \
    "$(echo "$quoted" | jq -r '.title')"

# list now has 3
n=$(curl -s "$BASE/api/todos" | jq 'length')
check "list has 3 todos" 3 "$n"

# get one by id
one=$(curl -s "$BASE/api/todos/$id")
check "GET /api/todos/{id} returns the todo" "Walk the dog" \
    "$(echo "$one" | jq -r '.title')"

# toggle
updated=$(curl -s -X PUT "$BASE/api/todos/$id")
check "PUT toggles done to true" "true" "$(echo "$updated" | jq -r '.done')"
doneInList=$(curl -s "$BASE/api/todos" | jq -r ".[] | select(.id == $id) | .done")
check "toggle persisted in list" "true" "$doneInList"
updated=$(curl -s -X PUT "$BASE/api/todos/$id")
check "PUT toggles done back to false" "false" "$(echo "$updated" | jq -r '.done')"

# delete
code=$(curl -s -o /dev/null -w '%{http_code}' -X DELETE "$BASE/api/todos/$id")
check "DELETE returns 200" 200 "$code"
n=$(curl -s "$BASE/api/todos" | jq 'length')
check "list has 2 todos after delete" 2 "$n"

# error cases
code=$(curl -s -o /dev/null -w '%{http_code}' -X DELETE "$BASE/api/todos/99999")
check "DELETE unknown id returns 404" 404 "$code"
code=$(curl -s -o /dev/null -w '%{http_code}' -X PUT "$BASE/api/todos/99999")
check "PUT unknown id returns 404" 404 "$code"
code=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/todos/99999")
check "GET unknown id returns 404" 404 "$code"
code=$(curl -s -o /dev/null -w '%{http_code}' "$BASE/api/todos/abc")
check "GET invalid id returns 400" 400 "$code"
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
    -d '{}' "$BASE/api/todos")
check "POST without title returns 400" 400 "$code"
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
    -d '{"title":""}' "$BASE/api/todos")
check "POST with empty title returns 400" 400 "$code"
code=$(curl -s -o /dev/null -w '%{http_code}' -X POST -H 'Content-Type: application/json' \
    -d 'not json at all' "$BASE/api/todos")
check "POST with invalid JSON returns 400" 400 "$code"

# --- stop the server -----------------------------------------------------
kill "$(cat server.pid)" 2>/dev/null
sleep 0.5

if [ "$FAIL" = 1 ]; then
    echo "TESTS FAILED"
    exit 1
fi
echo "ALL TESTS PASSED"
