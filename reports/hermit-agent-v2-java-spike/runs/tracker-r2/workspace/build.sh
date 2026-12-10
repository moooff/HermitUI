#!/usr/bin/env bash
# Build: compile, run unit tests, and package dist/issue-tracker-1.0.zip
set -euo pipefail
cd "$(dirname "$0")"

SQLITE_JDBC="${SQLITE_JDBC:-/usr/share/java/sqlite-jdbc.jar}"
JUNIT="${JUNIT:-/usr/share/java/junit-platform-console-standalone.jar}"

echo "== compile main =="
rm -rf out
mkdir -p out/classes out/test
find src/main/java -name '*.java' > out/sources.txt
javac -d out/classes @out/sources.txt

echo "== compile tests =="
find src/test/java -name '*.java' > out/test-sources.txt
javac -cp "out/classes:$JUNIT:$SQLITE_JDBC" -d out/test @out/test-sources.txt

echo "== run unit tests =="
java -jar "$JUNIT" execute \
  --class-path "out/classes:out/test:$JUNIT:$SQLITE_JDBC" \
  --scan-class-path --details=tree

echo "== build jar bundle =="
# make sure the frontend is complete (no CDN: Vue ships inside the jar)
if [ ! -f static/vue.global.prod.js ]; then
  if [ -f /usr/share/javascript/vue/vue.global.prod.js ]; then
    cp /usr/share/javascript/vue/vue.global.prod.js static/
  else
    echo "missing static/vue.global.prod.js and no system copy found" >&2
    exit 1
  fi
fi
STAGE=out/bundle
rm -rf "$STAGE" issue-tracker.jar
mkdir -p "$STAGE"
cp -r out/classes/. "$STAGE"/
cp -r static "$STAGE"/
# unpack the SQLite driver into the jar so nothing else is needed at runtime
(cd "$STAGE" && unzip -oq "$SQLITE_JDBC")
# our manifest must win over the driver's
mkdir -p "$STAGE/META-INF"
printf 'Manifest-Version: 1.0\nMain-Class: it.Main\n' > "$STAGE/META-INF/MANIFEST.MF"
jar --create --file issue-tracker.jar --manifest "$STAGE/META-INF/MANIFEST.MF" -C "$STAGE" .

echo "== package dist/issue-tracker-1.0.zip =="
rm -rf dist
mkdir -p dist
cp issue-tracker.jar dist/issue-tracker.jar
cat > dist/start.sh <<'EOF'
#!/bin/sh
# Start the issue tracker. PORT and DB_FILE can be set in the environment.
cd "$(dirname "$0")"
exec java -jar issue-tracker.jar "$@"
EOF
chmod +x dist/start.sh
[ -f README.md ] && cp README.md dist/README.md
cd dist
python3 - <<'EOF'
import zipfile, os
files = ["issue-tracker.jar", "start.sh"]
if os.path.exists("README.md"):
    files.append("README.md")
with zipfile.ZipFile("issue-tracker-1.0.zip", "w", zipfile.ZIP_DEFLATED) as z:
    for f in files:
        z.write(f, f)
EOF
cd ..
echo "== done: dist/issue-tracker-1.0.zip =="
ls -la dist/
