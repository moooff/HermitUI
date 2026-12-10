"""Run webcheck in the guest on the test files and on the pages the agent wrote in earlier runs."""
import base64, pathlib, sys, time
from playwright.sync_api import sync_playwright
L = pathlib.Path(__file__).resolve().parent
FILES = {f"t/{p.name}": p for p in sorted((L / "webcheck-tests").iterdir())}
for name in ["tracker-r1", "tracker-r2", "javaweb2-r1", "javaweb2-r2", "javaweb2-r3"]:
    FILES[f"pages/{name}.html"] = L / "results" / name / "workspace" / "static" / "index.html"
cmd = "mkdir -p t pages\n" + "".join(f"echo {base64.b64encode(p.read_bytes()).decode()} | base64 -d > {n}\n" for n, p in FILES.items())
cmd += "for f in t/ok.js t/bad.js t/syntax.js t/page.html pages/*.html; do echo \"== $f\"; time webcheck $f; echo \"exit $?\"; done 2>&1"
with sync_playwright() as pw:
    b = pw.chromium.launch(); page = b.new_page(); page.goto(pathlib.Path(sys.argv[1]).resolve().as_uri())
    t = time.time()
    while page.evaluate("() => PY.state") != "idle":
        if time.time() - t > 180: sys.exit("no boot")
        time.sleep(0.2)
    out = page.evaluate("async (c) => (await runInWorker(c, { lang: 'sh', timeoutMs: 600000, step: 1 })).output", cmd)
    print(out)
    b.close()
