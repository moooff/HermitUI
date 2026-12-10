#!/usr/bin/env bash
# Build the issue tracker: compile, run unit tests, package the deployable jar + zip.
set -euo pipefail
cd "$(dirname "$0")"

SQLITE_JDBC="${SQLITE_JDBC:-/usr/share/java/sqlite-jdbc.jar}"
JUNIT_JAR="${JUNIT_JAR:-/usr/share/java/junit-platform-console-standalone.jar}"

rm -rf build
mkdir -p build/classes build/test-classes

echo "== Compiling main =="
find src/main/java -name '*.java' > build/main-sources.txt
javac -d build/classes @build/main-sources.txt

echo "== Compiling tests =="
find src/test/java -name '*.java' > build/test-sources.txt
javac -cp "build/classes:$SQLITE_JDBC:$JUNIT_JAR" -d build/test-classes @build/test-sources.txt

echo "== Running unit tests =="
java -jar "$JUNIT_JAR" execute \
    --class-path "build/classes:build/test-classes:$SQLITE_JDBC" \
    --scan-class-path --details=tree

echo "== Building jar =="
rm -rf dist
mkdir -p dist
# Copy the SQLite driver into the jar so it is self-contained.
(cd build/classes && unzip -oq "$SQLITE_JDBC")
cat > build/MANIFEST.MF <<EOF
Manifest-Version: 1.0
Main-Class: tracker.Main
EOF
jar cfm dist/issue-tracker.jar build/MANIFEST.MF -C build/classes . -C . static

echo "== Building zip bundle =="
python3 - <<'PY'
import zipfile, os
with zipfile.ZipFile("dist/issue-tracker-1.0.zip", "w", zipfile.ZIP_DEFLATED) as z:
    z.write("dist/issue-tracker.jar", "issue-tracker.jar")
    z.write("start.sh", "start.sh")
    z.write("README.md", "README.md")
print("wrote dist/issue-tracker-1.0.zip")
PY

echo "== Done =="
ls -la dist
