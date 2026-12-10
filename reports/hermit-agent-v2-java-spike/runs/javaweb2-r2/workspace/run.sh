#!/usr/bin/env bash
# Compile and start the todo server on :8080 (override with PORT).
set -euo pipefail
cd "$(dirname "$0")"

mkdir -p build
javac -d build -cp /usr/share/java/sqlite-jdbc.jar src/TodoApp.java

PORT="${PORT:-8080}"
exec java -cp build:/usr/share/java/sqlite-jdbc.jar TodoApp
