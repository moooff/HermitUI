#!/usr/bin/env bash
# Build, test and bundle the issue tracker.
set -euo pipefail
cd "$(dirname "$0")"

SQLITE_JAR="${SQLITE_JAR:-/usr/share/java/sqlite-jdbc.jar}"
JUNIT_JAR="${JUNIT_JAR:-/usr/share/java/junit-platform-console-standalone.jar}"

BUILD=build
DIST=dist
STAGE="$BUILD/stage"

echo "==> Cleaning"
rm -rf "$BUILD" "$DIST"
mkdir -p "$BUILD/classes" "$BUILD/test-classes" "$STAGE" "$DIST"

echo "==> Compiling main"
find src/main/java -name '*.java' > "$BUILD/main-sources.txt"
javac -d "$BUILD/classes" -cp "$SQLITE_JAR" @"$BUILD/main-sources.txt"

echo "==> Compiling tests"
find src/test/java -name '*.java' > "$BUILD/test-sources.txt"
javac -d "$BUILD/test-classes" -cp "$SQLITE_JAR:$BUILD/classes:$JUNIT_JAR" @"$BUILD/test-sources.txt"

echo "==> Running unit tests"
java -jar "$JUNIT_JAR" execute \
  --class-path "$BUILD/classes:$BUILD/test-classes:$SQLITE_JAR" \
  --scan-class-path --disable-ansi-colors

echo "==> Assembling bundle"
cp -r "$BUILD/classes/." "$STAGE/"
cp -r static "$STAGE/static"
# Merge the SQLite JDBC driver into the jar (classes + native libs + services).
( cd "$STAGE" && unzip -oq "$SQLITE_JAR" )
rm -f "$STAGE/META-INF/MANIFEST.MF"   # we generate our own

jar cfe "$DIST/issue-tracker.jar" tracker.Main -C "$STAGE" .

# start.sh so the bundle can be launched without typing the java command.
cat > "$DIST/start.sh" <<'EOF'
#!/usr/bin/env bash
# Start the issue tracker. Port and database file can be set via env vars.
set -euo pipefail
cd "$(dirname "$0")"
exec java -jar issue-tracker.jar
EOF
chmod +x "$DIST/start.sh"

echo "==> Building zip"
( cd "$DIST" && python3 - <<'PY'
import zipfile
with zipfile.ZipFile('issue-tracker-1.0.zip','w',zipfile.ZIP_DEFLATED) as z:
    z.write('issue-tracker.jar')
    z.write('start.sh')
PY
)

echo "==> Done"
ls -la "$DIST"
