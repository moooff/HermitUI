#!/usr/bin/env bash
# Compile and start the todo server (port 8080 by default).
set -euo pipefail
cd "$(dirname "$0")"

mkdir -p out
javac -cp /usr/share/java/sqlite-jdbc.jar -d out src/TodoServer.java
java -cp out:/usr/share/java/sqlite-jdbc.jar TodoServer "$@"
