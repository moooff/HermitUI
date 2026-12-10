#!/usr/bin/env bash
# Build the issue tracker: compile, run unit tests, build the deployable bundle.
set -euo pipefail
cd "$(dirname "$0")"

SQLITE_JDBC="${SQLITE_JDBC:-/usr/share/java/sqlite-jdbc.jar}"
JUNIT_JAR="${JUNIT_JAR:-/usr/share/java/junit-platform-console-standalone.jar}"
VUE_JS="${VUE_JS:-/usr/share/javascript/vue/vue.global.prod.js}"

if [[ ! -f "$SQLITE_JDBC" ]]; then
  echo "ERROR: SQLite JDBC driver not found at $SQLITE_JDBC" >&2
  exit 1
fi
if [[ ! -f "$VUE_JS" ]]; then
  echo "ERROR: Vue.js not found at $VUE_JS" >&2
  exit 1
fi

echo "== Compiling main =="
rm -rf build/classes
mkdir -p build/classes
javac -cp "$SQLITE_JDBC" -d build/classes $(find src/main/java -name '*.java')

echo "== Compiling and running unit tests =="
rm -rf build/test-classes
mkdir -p build/test-classes
if [[ -f "$JUNIT_JAR" ]]; then
  javac -cp "$SQLITE_JDBC:$JUNIT_JAR:build/classes" -d build/test-classes $(find src/test/java -name '*.java')
  java -jar "$JUNIT_JAR" execute \
       --class-path "build/classes:build/test-classes:$SQLITE_JDBC" \
       --scan-class-path 2>&1
else
  echo "JUnit jar not found; skipping unit tests" >&2
fi

echo "== Building bundle =="
rm -rf dist build/jar
mkdir -p build/jar

# Copy compiled classes and frontend into the jar staging area.
cp -r build/classes/* build/jar/
mkdir -p build/jar/static
cp static/index.html build/jar/static/
cp "$VUE_JS" build/jar/static/vue.global.prod.js

# Merge the SQLite driver's classes directly into the jar (so org.sqlite.JDBC
# is a top-level class on the app classpath when running `java -jar`).
cd build/jar
jar xf "$SQLITE_JDBC"
rm -f META-INF/MANIFEST.MF 2>/dev/null || true
cd -

# Manifest with our main class (no Class-Path needed; driver is merged in).
mkdir -p build/jar/META-INF
cat > build/jar/META-INF/MANIFEST.MF <<EOF
Manifest-Version: 1.0
Main-Class: issuetracker.Main
EOF

jar cfm dist/issue-tracker.jar build/jar/META-INF/MANIFEST.MF -C build/jar .

# start.sh convenience wrapper (runs from the jar's directory).
cat > dist/start.sh <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
exec java -jar issue-tracker.jar
EOF
chmod +x dist/start.sh

# Bundle into a zip (no `zip` binary needed; use Python).
python3 - <<'EOF'
import os, zipfile
out = "dist/issue-tracker-1.0.zip"
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    z.write("dist/issue-tracker.jar", "issue-tracker.jar")
    z.write("dist/start.sh", "start.sh")
print("Wrote", out, os.path.getsize(out), "bytes")
EOF

echo "== Done =="
echo "  dist/issue-tracker.jar"
echo "  dist/issue-tracker-1.0.zip"
