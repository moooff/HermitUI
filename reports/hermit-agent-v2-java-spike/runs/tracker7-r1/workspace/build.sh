#!/usr/bin/env bash
# Compile, run the unit tests and build the deployable bundle in dist/.
set -euo pipefail
cd "$(dirname "$0")"

JUNIT_JAR=/usr/share/java/junit-platform-console-standalone.jar
SQLITE_JAR=/usr/share/java/sqlite-jdbc.jar
OUT=out
DIST=dist
VERSION=1.0

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/test-classes" "$DIST"

echo "== compiling main =="
find src/main/java -name '*.java' > "$OUT/main-sources.txt"
javac -d "$OUT/classes" @"$OUT/main-sources.txt"

echo "== compiling tests =="
find src/test/java -name '*.java' > "$OUT/test-sources.txt"
javac -cp "$OUT/classes:$SQLITE_JAR:$JUNIT_JAR" -d "$OUT/test-classes" @"$OUT/test-sources.txt"

echo "== running unit tests =="
java -jar "$JUNIT_JAR" execute \
  --class-path "$OUT/classes:$OUT/test-classes:$SQLITE_JAR" \
  --scan-class-path \
  --disable-ansi-colors

echo "== building jar (merging the SQLite driver) =="
rm -rf "$OUT/jar-merge" "$OUT/static-merge"
mkdir -p "$OUT/jar-merge" "$OUT/static-merge"
cd "$OUT/jar-merge"
unzip -q -o "$SQLITE_JAR"
# drop the driver's own signature files (they would break the merged jar)
rm -f META-INF/*.SF META-INF/*.RSA META-INF/*.DSA
cd -
cp -r static/. "$OUT/static-merge/"
jar --create --file "$OUT/issue-tracker.jar" \
  --main-class issuetracker.Main \
  -C "$OUT/classes" . \
  -C "$OUT/static-merge" . \
  -C "$OUT/jar-merge" .

cp "$OUT/issue-tracker.jar" "$DIST/issue-tracker.jar"
cp start.sh "$DIST/start.sh"
chmod +x "$DIST/start.sh"

echo "== building zip =="
python3 - "$DIST" "$VERSION" <<'EOF'
import os, sys, zipfile
dist, version = sys.argv[1], sys.argv[2]
name = f"issue-tracker-{version}.zip"
with zipfile.ZipFile(os.path.join(dist, name), "w", zipfile.ZIP_DEFLATED) as z:
    z.write(os.path.join(dist, "issue-tracker.jar"), "issue-tracker.jar")
    z.write(os.path.join(dist, "start.sh"), "start.sh")
EOF

echo "done: $DIST/issue-tracker-$VERSION.zip"
