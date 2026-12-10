import pathlib, sys, time
from playwright.sync_api import sync_playwright
CMD = r"""
mkdir -p jt/src jt/out && cd jt && cat > src/CalcTest.java <<'J'
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class CalcTest { @Test void adds() { assertEquals(4, 2 + 2); } }
J
time javac -d out -cp /usr/share/java/junit-platform-console-standalone.jar src/CalcTest.java
time java -jar /usr/share/java/junit-platform-console-standalone.jar execute --class-path out --scan-class-path --details=summary 2>&1 | tail -8
which zip unzip; jar --version
"""
with sync_playwright() as pw:
    b = pw.chromium.launch(); page = b.new_page(); page.goto(pathlib.Path(sys.argv[1]).resolve().as_uri())
    while page.evaluate("() => PY.state") != "idle": time.sleep(0.2)
    r = page.evaluate("async (c) => (await runInWorker(c, { lang: 'sh', timeoutMs: 600000, step: 1 })).output", CMD)
    print(r[-2000:]); print("maxTokens", page.evaluate("() => SETTINGS.maxTokens")); b.close()
