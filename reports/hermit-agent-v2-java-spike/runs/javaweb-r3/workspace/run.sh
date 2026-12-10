#!/usr/bin/env bash
# Compile and start the todo server.
set -euo pipefail
cd "$(dirname "$0")"

JDBC=/usr/share/java/sqlite-jdbc.jar
CP="out:$JDBC"

echo "Compiling..."
mkdir -p out
javac -cp "$CP" -d out src/TodoServer.java

echo "Starting server on http://127.0.0.1:8080/ ..."
# Start in the background so this script returns; log to server.log.
nohup java -cp "$CP" TodoServer > server.log 2>&1 &
echo $! > server.pid
echo "Server started (pid $(cat server.pid)). Log: server.log"
