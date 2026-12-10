#!/usr/bin/env bash
# Compile, run the unit tests, and build dist/issue-tracker.jar and dist/issue-tracker-1.0.zip.
# Library locations can be overridden: SQLITE_JDBC, JUNIT_JAR, VUE_JS.
set -euo pipefail
cd "$(dirname "$0")"

VERSION=1.0
SQLITE_JDBC=${SQLITE_JDBC:-/usr/share/java/sqlite-jdbc.jar}
JUNIT_JAR=${JUNIT_JAR:-/usr/share/java/junit-platform-console-standalone.jar}
VUE_JS=${VUE_JS:-/usr/share/javascript/vue/vue.global.prod.js}
for f in "$SQLITE_JDBC" "$JUNIT_JAR" "$VUE_JS"; do
  [ -f "$f" ] || { echo "build.sh: missing $f (see README.md, Build)" >&2; exit 1; }
done

rm -rf build dist
mkdir -p build/classes build/test-classes build/jar dist

echo "== compile"
find src/main/java -name '*.java' > build/main.txt
javac --release 21 -Xlint:all,-serial -Werror -encoding UTF-8 -d build/classes @build/main.txt

echo "== unit tests"
find src/test/java -name '*.java' > build/test.txt
javac --release 21 -encoding UTF-8 -cp "build/classes:$JUNIT_JAR" -d build/test-classes @build/test.txt
java -jar "$JUNIT_JAR" execute --class-path "build/classes:build/test-classes:$SQLITE_JDBC" \
  --scan-class-path --fail-if-no-tests --disable-banner --details=summary --details-theme=ascii

echo "== jar"
# One self-contained jar: our classes, the frontend under /static and the SQLite driver
# (its classes, native libraries and META-INF/services entry; not its manifest).
cp -r build/classes/. build/jar/
mkdir -p build/jar/static
cp static/index.html build/jar/static/
cp "$VUE_JS" build/jar/static/vue.global.prod.js
(cd build/jar && jar xf "$(realpath "$SQLITE_JDBC")" && rm -f META-INF/MANIFEST.MF META-INF/*.SF META-INF/*.RSA META-INF/*.DSA)
# Enable-Native-Access: the driver loads its native library; Java 22+ warns without it, 21 ignores it.
printf 'Main-Class: tracker.Main\nEnable-Native-Access: ALL-UNNAMED\n' > build/manifest.txt
jar --create --file dist/issue-tracker.jar --manifest build/manifest.txt -C build/jar .

echo "== bundle"
STAGE=build/issue-tracker-$VERSION
mkdir -p "$STAGE"
cp dist/issue-tracker.jar start.sh README.md "$STAGE/"
# python3 rather than zip(1): not every machine has zip, and this keeps start.sh executable.
python3 - "$STAGE" "dist/issue-tracker-$VERSION.zip" <<'PY'
import os, sys, zipfile
stage, out = sys.argv[1], sys.argv[2]
top = os.path.basename(stage)
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for name in sorted(os.listdir(stage)):
        info = zipfile.ZipInfo(f"{top}/{name}", date_time=(2026, 1, 1, 0, 0, 0))
        info.external_attr = (0o755 if name.endswith(".sh") else 0o644) << 16
        info.compress_type = zipfile.ZIP_DEFLATED
        with open(os.path.join(stage, name), "rb") as f:
            z.writestr(info, f.read())
PY
ls -l dist
echo "== build ok"
