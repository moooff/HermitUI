#!/usr/bin/env bash
# Build the issue tracker: compile, run the JUnit service tests, bundle the jar and the zip.
#
#   ./build.sh              compile + unit tests + dist/issue-tracker-1.0.zip
#   ./build.sh --no-tests   skip the unit tests (fast iteration)
#
# Needs JDK 21+, /usr/share/java/sqlite-jdbc.jar and the JUnit console jar.
set -euo pipefail

cd "$(dirname "$0")"

JDBC_JAR=/usr/share/java/sqlite-jdbc.jar
JUNIT_JAR=/usr/share/java/junit-platform-console-standalone.jar
VERSION=1.0
APP_NAME=issue-tracker
BUILD=build
CLASSES=$BUILD/classes
TEST_CLASSES=$BUILD/test-classes
STAGE=$BUILD/stage
DIST=dist
ZIP="$PWD/$DIST/$APP_NAME-$VERSION.zip"   # absolute: jar writes relative paths next to its cwd

[ -f "$JDBC_JAR" ] || { echo "ERROR: SQLite JDBC driver missing: $JDBC_JAR" >&2; exit 1; }
[ -f static/index.html ] || { echo "ERROR: static/index.html missing (run the frontend step)" >&2; exit 1; }
[ -f static/vue.global.prod.js ] || { echo "ERROR: static/vue.global.prod.js missing" >&2; exit 1; }

echo "== [1/4] clean =="
rm -rf "$BUILD" "$DIST"
mkdir -p "$CLASSES" "$TEST_CLASSES" "$STAGE" "$DIST"

echo "== [2/4] compile =="
javac --release 21 -encoding UTF-8 -d "$CLASSES" $(find src/main/java -name '*.java')
echo "   ok: $(find "$CLASSES" -name '*.class' | wc -l) classes"

echo "== [3/4] unit tests =="
if [ "${1:-}" = "--no-tests" ]; then
  echo "   skipped (--no-tests)"
else
  javac --release 21 -encoding UTF-8 -cp "$CLASSES:$JUNIT_JAR" -d "$TEST_CLASSES" \
      $(find src/test/java -name '*.java')
  java -jar "$JUNIT_JAR" execute --class-path "$CLASSES:$TEST_CLASSES:$JDBC_JAR" \
      --scan-class-path "$TEST_CLASSES" --details=summary --disable-ansi-colors
fi

echo "== [4/4] bundle =="
# One self-contained jar: app classes + frontend + the SQLite driver (classes and native libs).
cp -r "$CLASSES/." "$STAGE/"
mkdir -p "$STAGE/static"
cp static/index.html static/app.js static/vue.global.prod.js "$STAGE/static/"
# unpack the driver into the same jar: org/sqlite/** classes and org/sqlite/native/** libs,
# plus META-INF/versions for the multi-release part
(cd "$STAGE" && jar --extract --file "$JDBC_JAR")
rm -rf "$STAGE/META-INF"          # driver's MANIFEST/maven metadata: not needed

printf 'Manifest-Version: 1.0\nMain-Class: issue.Main\n' > "$STAGE/MANIFEST.MF"
JAR=$BUILD/$APP_NAME.jar
jar --create --file "$JAR" --manifest "$STAGE/MANIFEST.MF" -C "$STAGE" .

cat > "$STAGE/start.sh" <<'SH'
#!/usr/bin/env bash
# Start the issue tracker from this folder. Environment: PORT (default 8080), HOST
# (default 0.0.0.0), DB_PATH (default ./issue-tracker.db). Nothing else is required.
set -euo pipefail
cd "$(dirname "$0")"
exec java ${JAVA_OPTS:-} -Dfile.encoding=UTF-8 -jar issue-tracker.jar
SH
chmod +x "$STAGE/start.sh"

cat > "$STAGE/README.txt" <<'TXT'
Issue Tracker 1.0 - deployment bundle
-------------------------------------
Requires Java 21 or newer. Unzip anywhere and run:

    ./start.sh                              # or: bash start.sh (zip may drop the +x bit)
    PORT=9090 DB_PATH=/tmp/it.db ./start.sh
    java -jar issue-tracker.jar             # same thing

Then open http://localhost:8080/

Settings (environment variables):
  PORT        HTTP port              (default 8080)
  HOST        bind address           (default 0.0.0.0)
  DB_PATH     SQLite database file   (default ./issue-tracker.db)
  STATIC_DIR  frontend folder        (default: static/ inside the jar)
TXT

# The zip contains the jar, the start script and the notes. jar resolves relative paths from the
# working directory, so give it the absolute zip path while packing from inside package/.
rm -rf "$STAGE/package"
mkdir -p "$STAGE/package"
cp "$JAR" "$STAGE/start.sh" "$STAGE/README.txt" "$STAGE/package/"
(cd "$STAGE/package" && jar --create --file "$ZIP" issue-tracker.jar start.sh README.txt)

echo "   ok: $JAR ($(du -h "$JAR" | cut -f1))"
echo "   ok: $ZIP ($(du -h "$ZIP" | cut -f1))"
echo "Build finished."