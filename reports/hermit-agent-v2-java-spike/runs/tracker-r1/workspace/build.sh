#!/usr/bin/env bash
# Compiles the app, runs the JUnit unit tests, and builds the deployable bundle.
set -euo pipefail
cd "$(dirname "$0")"

JUNIT=/usr/share/java/junit-platform-console-standalone.jar
SQLITE=/usr/share/java/sqlite-jdbc.jar
OUT=out
TEST_OUT=test-out
STAGE=jar-staging
JAR=issue-tracker.jar
DIST=dist
ZIP="$DIST/issue-tracker-1.0.zip"

echo "== compile main =="
rm -rf "$OUT"
mkdir -p "$OUT"
javac -cp "$SQLITE" -d "$OUT" $(find src/main/java -name '*.java')

echo "== compile + run unit tests =="
rm -rf "$TEST_OUT"
mkdir -p "$TEST_OUT"
javac -cp "$OUT:$SQLITE:$JUNIT" -d "$TEST_OUT" $(find src/test/java -name '*.java')
java -jar "$JUNIT" execute \
  --class-path "$OUT:$TEST_OUT:$SQLITE" \
  --scan-class-path --disable-ansi-colors --fail-if-no-tests

echo "== build jar (classes + frontend + sqlite driver) =="
rm -rf "$STAGE" "$JAR"
mkdir -p "$STAGE"
cp -r "$OUT"/. "$STAGE"/
cp -r static "$STAGE"/static
# unpack the sqlite driver so its classes live inside the jar
(cd "$STAGE" && unzip -oq "$SQLITE")

cat > MANIFEST.MF <<'EOF'
Manifest-Version: 1.0
Main-Class: it.Main
EOF

jar cfm "$JAR" MANIFEST.MF -C "$STAGE" .

echo "== build bundle =="
rm -rf "$DIST"
mkdir -p "$DIST"
cp "$JAR" "$DIST/"
cat > "$DIST/start.sh" <<'EOF'
#!/usr/bin/env bash
# Start the issue tracker. Port and database file can be set with env vars.
#   PORT=9000 DB=/tmp/it.db ./start.sh
cd "$(dirname "$0")"
exec java -jar issue-tracker.jar
EOF
chmod +x "$DIST/start.sh"
rm -f "$ZIP"
python3 - "$DIST" <<'PY'
import os, sys, zipfile
d = sys.argv[1]
with zipfile.ZipFile(os.path.join(d, "issue-tracker-1.0.zip"), "w", zipfile.ZIP_DEFLATED) as z:
    for name in ("issue-tracker.jar", "start.sh"):
        z.write(os.path.join(d, name), name)
PY

rm -rf "$STAGE" "$JAR" MANIFEST.MF
echo "Built $ZIP"
ls -la "$DIST"
