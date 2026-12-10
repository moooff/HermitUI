#!/usr/bin/env bash
# test.sh - start the todo server, exercise every endpoint, verify responses,
# then stop the server. Exits non-zero if any check fails.
set -uo pipefail
cd "$(dirname "$0")"

BASE=http://127.0.0.1:8080
JDBC=/usr/share/java/sqlite-jdbc.jar
CP="out:$JDBC"
FAILS=0
PASSES=0
ST=/tmp/todo_test_status

pass() { PASSES=$((PASSES+1)); printf '  PASS: %s\n' "$1"; }
fail() { FAILS=$((FAILS+1)); printf '  FAIL: %s\n        expected: %s\n        actual:   %s\n' "$1" "$2" "$3"; }
assert_eq() { if [ "$2" = "$3" ]; then pass "$1"; else fail "$1" "$2" "$3"; fi; }

# req METHOD PATH [BODY]  -> body on stdout, HTTP status code on stderr.
req() { ./req "$1" 127.0.0.1 8080 "$2" "${3:-}"; }

cleanup() {
  if [ -n "${SERVER_PID:-}" ] && kill -0 "$SERVER_PID" 2>/dev/null; then
    kill "$SERVER_PID" 2>/dev/null
    for _ in $(seq 1 20); do kill -0 "$SERVER_PID" 2>/dev/null || break; sleep 0.1; done
    kill -9 "$SERVER_PID" 2>/dev/null
  fi
  rm -f server.pid req req.c "$ST"
}
trap cleanup EXIT

echo "=== Todo app test suite ==="

# Clean slate: stop any stale server, remove the test database.
pkill -f "TodoServer" 2>/dev/null || true
sleep 0.3
rm -f todos.db server.log

# Build the tiny PUT/DELETE/POST helper (busybox wget has no PUT/DELETE).
cat > req.c <<'CEOF'
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <netdb.h>
#include <unistd.h>
int main(int argc, char **argv) {
    if (argc < 5) { fprintf(stderr, "0\n"); return 2; }
    const char *method = argv[1], *host = argv[2], *port = argv[3], *path = argv[4];
    const char *body = argc > 5 ? argv[5] : "";
    size_t blen = strlen(body);
    struct addrinfo hints = {0}, *res = NULL;
    hints.ai_family = AF_INET; hints.ai_socktype = SOCK_STREAM;
    if (getaddrinfo(host, port, &hints, &res) != 0) { fprintf(stderr, "0\n"); return 1; }
    int fd = socket(res->ai_family, res->ai_socktype, res->ai_protocol);
    if (fd < 0) { fprintf(stderr, "0\n"); return 1; }
    if (connect(fd, res->ai_addr, res->ai_addrlen) != 0) { fprintf(stderr, "0\n"); return 1; }
    char hdr[1024];
    int hl = snprintf(hdr, sizeof hdr,
        "%s %s HTTP/1.1\r\nHost: %s:%s\r\nConnection: close\r\n"
        "Content-Length: %zu\r\nContent-Type: application/json\r\n\r\n",
        method, path, host, port, blen);
    write(fd, hdr, hl);
    if (blen) write(fd, body, blen);
    shutdown(fd, SHUT_WR);
    char buf[1 << 20]; ssize_t n; int total = 0;
    while ((n = read(fd, buf + total, sizeof buf - 1 - total)) > 0) {
        total += n; if (total == (int)sizeof buf - 1) break;
    }
    buf[total] = 0; close(fd); freeaddrinfo(res);
    char code[8] = "0"; sscanf(buf, "HTTP/1.1 %7s", code);
    fprintf(stderr, "%s\n", code);
    char *bs = strstr(buf, "\r\n\r\n"); if (bs) bs += 4; else bs = buf;
    printf("%s", bs);
    return 0;
}
CEOF
tcc -o req req.c || { echo "could not build req helper"; exit 1; }

# Compile and start the server.
echo "Compiling..."
mkdir -p out
javac -cp "$CP" -d out src/TodoServer.java || { echo "compile failed"; exit 1; }
echo "Starting server..."
nohup java -cp "$CP" TodoServer > server.log 2>&1 &
SERVER_PID=$!
echo $! > server.pid

# Wait for readiness.
READY=0
for _ in $(seq 1 60); do
  if wget -q -O /dev/null "$BASE/api/todos" 2>/dev/null; then READY=1; break; fi
  sleep 0.2
done
if [ "$READY" != 1 ]; then
  echo "server did not become ready"; cat server.log; exit 1
fi
echo "Server ready (pid $SERVER_PID)."
echo

# --- GET /api/todos (initially empty) ---
b=$(req GET /api/todos 2>"$ST")
assert_eq "initial GET status 200" "200" "$(cat "$ST")"
assert_eq "initial list is empty" "[]" "$(echo "$b" | jq -S -c .)"

# --- POST /api/todos (create) ---
b=$(req POST /api/todos '{"title":"Buy milk"}' 2>"$ST")
ID1=$(echo "$b" | jq -r '.id')
assert_eq "create returns 201" "201" "$(cat "$ST")"
assert_eq "created title" "Buy milk" "$(echo "$b" | jq -r '.title')"
assert_eq "created done=false" "false" "$(echo "$b" | jq -r '.done')"
assert_eq "created id is numeric" "1" "$(echo "$ID1" | grep -c '^[0-9]*$')"

b=$(req POST /api/todos '{"title":"Walk the dog"}' 2>"$ST")
ID2=$(echo "$b" | jq -r '.id')
assert_eq "second create returns 201" "201" "$(cat "$ST")"
assert_eq "second title" "Walk the dog" "$(echo "$b" | jq -r '.title')"

# --- GET /api/todos (two items) ---
b=$(req GET /api/todos 2>"$ST")
assert_eq "two items present" "2" "$(echo "$b" | jq 'length')"
assert_eq "first title" "Buy milk" "$(echo "$b" | jq -r ".[] | select(.id==$ID1) .title")"
assert_eq "second title" "Walk the dog" "$(echo "$b" | jq -r ".[] | select(.id==$ID2) .title")"

# --- PUT /api/todos/{id} (toggle done) ---
b=$(req PUT "/api/todos/$ID1" 2>"$ST")
assert_eq "toggle returns 200" "200" "$(cat "$ST")"
assert_eq "toggled item now done=true" "true" "$(echo "$b" | jq -r '.done')"
b=$(req GET /api/todos 2>"$ST")
assert_eq "list reflects toggle" "true" "$(echo "$b" | jq -r ".[] | select(.id==$ID1) .done")"
assert_eq "other item still done=false" "false" "$(echo "$b" | jq -r ".[] | select(.id==$ID2) .done")"

b=$(req PUT "/api/todos/$ID1" 2>"$ST")
assert_eq "toggle back done=false" "false" "$(echo "$b" | jq -r '.done')"

# --- DELETE /api/todos/{id} ---
req DELETE "/api/todos/$ID2" >/dev/null 2>"$ST"
assert_eq "delete returns 204" "204" "$(cat "$ST")"
b=$(req GET /api/todos 2>"$ST")
assert_eq "one item remains" "1" "$(echo "$b" | jq 'length')"
assert_eq "remaining id is ID1" "$ID1" "$(echo "$b" | jq -r '.[0].id')"

req DELETE "/api/todos/$ID1" >/dev/null 2>"$ST"
b=$(req GET /api/todos 2>"$ST")
assert_eq "final list empty" "[]" "$(echo "$b" | jq -S -c .)"

# --- Error handling ---
req GET /api/todos/999999 >/dev/null 2>"$ST"
assert_eq "GET missing id -> 404" "404" "$(cat "$ST")"
req DELETE /api/todos/999999 >/dev/null 2>"$ST"
assert_eq "DELETE missing id -> 404" "404" "$(cat "$ST")"
req POST /api/todos '{}' >/dev/null 2>"$ST"
assert_eq "POST without title -> 400" "400" "$(cat "$ST")"

# --- Static page ---
b=$(req GET / 2>"$ST")
assert_eq "index served 200" "200" "$(cat "$ST")"
echo "$b" | grep -q 'id="app"' && pass "index has Vue app root" || fail "index has Vue app root" "present" "missing"
echo "$b" | grep -q 'src="/vue.global.prod.js"' && pass "index loads local Vue (no CDN)" || fail "index loads local Vue (no CDN)" "present" "missing"
b=$(req GET /vue.global.prod.js 2>"$ST")
assert_eq "vue.js served 200" "200" "$(cat "$ST")"
echo "$b" | grep -qi 'vue' && pass "vue.js content present" || fail "vue.js content present" "vue" "none"
req GET /nope.js >/dev/null 2>"$ST"
assert_eq "unknown static path -> 404" "404" "$(cat "$ST")"

echo
echo "=== Results: $PASSES passed, $FAILS failed ==="
[ "$FAILS" -eq 0 ] || exit 1
echo "All tests passed."
