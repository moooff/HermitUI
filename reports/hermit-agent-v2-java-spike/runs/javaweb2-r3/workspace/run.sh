#!/usr/bin/env bash
# Compile and start the todo server in the background.
set -euo pipefail
cd "$(dirname "$0")"

PORT="${PORT:-8080}"
BASE="http://localhost:$PORT"

# Make the frontend self-contained (no CDN).
cp -f /usr/share/javascript/vue/vue.global.prod.js static/vue.global.prod.js

javac -cp /usr/share/java/sqlite-jdbc.jar -d out src/TodoApp.java

# Stop a previous instance if one is still running.
if [ -f server.pid ] && kill -0 "$(cat server.pid)" 2>/dev/null; then
    kill "$(cat server.pid)" || true
    sleep 0.5
fi

nohup java -cp "out:/usr/share/java/sqlite-jdbc.jar" TodoApp > server.log 2>&1 &
echo $! > server.pid

# Wait until the server answers.
for _ in $(seq 1 100); do
    if curl -sf -o /dev/null "$BASE/"; then
        echo "Server is up: $BASE (pid $(cat server.pid))"
        exit 0
    fi
    sleep 0.2
done
echo "Server failed to start; see server.log" >&2
exit 1
