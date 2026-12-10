#!/bin/sh
# Starts the issue tracker from this folder. Environment:
#   PORT       HTTP port (default 8080)
#   DB_PATH    SQLite database file (default tracker.db, in this folder)
#   BIND       address to listen on (default 0.0.0.0)
#   JAVA_OPTS  extra JVM options
cd "$(dirname "$0")" || exit 1
exec java $JAVA_OPTS -jar issue-tracker.jar "$@"
