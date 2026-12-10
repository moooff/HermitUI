#!/usr/bin/env bash
# Build the shop app: compile, run unit tests, and produce the deployable bundle.
set -euo pipefail
cd "$(dirname "$0")"

SQLITE_JAR=/usr/share/java/sqlite-jdbc.jar
JUNIT_JAR=/usr/share/java/junit-platform-console-standalone.jar

echo "==> Compiling main sources"
rm -rf build/classes
mkdir -p build/classes
find src/main/java -name '*.java' > build/sources.txt
javac -d build/classes -cp "$SQLITE_JAR" @build/sources.txt

echo "==> Compiling tests"
mkdir -p build/test-classes
find src/test/java -name '*.java' > build/test-sources.txt
javac -d build/test-classes -cp "build/classes:$SQLITE_JAR:$JUNIT_JAR" @build/test-sources.txt

echo "==> Running unit tests"
java -jar "$JUNIT_JAR" execute \
  --class-path "build/classes:build/test-classes:$SQLITE_JAR" \
  --scan-class-path --disable-ansi-colors

echo "==> Building bundle (dist/shop-1.0.zip)"
rm -rf build/bundle dist
mkdir -p build/bundle/static dist
# classes + frontend go inside the jar
cp -r build/classes/* build/bundle/
cp -r static/* build/bundle/static/
# unpack the SQLite driver so its classes + META-INF/services are directly in the jar
cd build/bundle && jar xf "$SQLITE_JAR" && rm -f META-INF/MANIFEST.MF && cd ../..
# jar manifest: main class (driver is unpacked into the jar, no external classpath)
cat > build/bundle/MANIFEST.txt <<'EOF'
Manifest-Version: 1.0
Main-Class: shop.Main
EOF
jar cfm dist/shop.jar build/bundle/MANIFEST.txt -C build/bundle shop -C build/bundle static -C build/bundle org -C build/bundle META-INF
# start.sh inside the zip so `unzip && ./start.sh` works
cat > build/bundle-start.sh <<'EOF'
#!/usr/bin/env bash
cd "$(dirname "$0")"
exec java -jar shop.jar
EOF
cp build/bundle-start.sh dist/start.sh
chmod +x dist/start.sh
# zip: shop.jar + start.sh (use python zipfile; the zip binary may be absent)
python3 - <<'PY'
import zipfile, os
os.chdir("dist")
with zipfile.ZipFile("shop-1.0.zip", "w", zipfile.ZIP_DEFLATED) as z:
    for name in ("shop.jar", "start.sh"):
        z.write(name)
print("wrote dist/shop-1.0.zip")
PY
echo "==> Done: dist/shop-1.0.zip"
