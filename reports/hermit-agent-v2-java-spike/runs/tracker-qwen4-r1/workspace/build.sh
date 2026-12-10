#!/bin/sh
# Build: compile sources, run JUnit unit tests, build dist/issue-tracker-1.0.zip
set -e
cd "$(dirname "$0")"

BUILD=build
CLASSES=$BUILD/classes
TEST_CLASSES=$BUILD/test-classes
STANDALONE=/usr/share/java/junit-platform-console-standalone.jar
SQLITE=/usr/share/java/sqlite-jdbc.jar

rm -rf "$BUILD" dist
mkdir -p "$CLASSES" "$TEST_CLASSES" dist/bundle

echo "== compiling main sources =="
find src/main/java -name '*.java' > "$BUILD/sources.txt"
javac -d "$CLASSES" @"$BUILD/sources.txt"

echo "== compiling tests =="
find src/test/java -name '*.java' > "$BUILD/test-sources.txt"
javac -cp "$CLASSES:$STANDALONE" -d "$TEST_CLASSES" @"$BUILD/test-sources.txt"

echo "== running unit tests =="
java -jar "$STANDALONE" execute \
  --class-path "$CLASSES:$TEST_CLASSES:$SQLITE" \
  --scan-class-path "$TEST_CLASSES" \
  --details=summary

echo "== building bundle =="
# jar layout: issuetracker.jar (classes + static/ resources) plus sqlite driver extracted at runtime?
# Simpler: put driver classes inside the jar too, so nothing else is needed.
mkdir -p "$BUILD/jarroot"
cp -r "$CLASSES"/* "$BUILD/jarroot/"
mkdir -p "$BUILD/jarroot/static"
cp static/index.html static/vue.global.prod.js "$BUILD/jarroot/static/"

# unpack the SQLite driver into the jar root so no external jars are needed
cd "$BUILD/jarroot"
jar xf "$SQLITE"
# driver's META-INF would clash with ours; keep only the driver's manifest-free files
rm -rf META-INF
cd ../..

jar --create --file "$BUILD/issue-tracker.jar" \
    --main-class issuetracker.Main \
    -C "$BUILD/jarroot" .

cp "$BUILD/issue-tracker.jar" dist/bundle/issue-tracker.jar

cat > dist/bundle/start.sh <<'STARTEOF'
#!/bin/sh
# Start the issue tracker. PORT and DB_FILE can be set via environment variables.
cd "$(dirname "$0")"
exec java -jar issue-tracker.jar
STARTEOF
chmod +x dist/bundle/start.sh

cat > dist/bundle/README.txt <<'EOF'
Issue Tracker 1.0
-----------------
Requires: Java 21 or newer (nothing else).

Start:    ./start.sh   or   java -jar issue-tracker.jar
Port:     PORT=9090 java -jar issue-tracker.jar   (default 8080)
Database: DB_FILE=/path/data.db java -jar issue-tracker.jar   (default issuetracker.db)

Open http://localhost:8080 in a browser.
EOF

cd dist
rm -f issue-tracker-1.0.zip
python3 - <<'PYEOF'
import zipfile, os
with zipfile.ZipFile('issue-tracker-1.0.zip', 'w', zipfile.ZIP_DEFLATED) as z:
    for root, dirs, files in os.walk('bundle'):
        for f in sorted(files):
            p = os.path.join(root, f)
            z.write(p, os.path.relpath(p, 'bundle'))
PYEOF
cd ..

echo "OK: dist/issue-tracker-1.0.zip"
