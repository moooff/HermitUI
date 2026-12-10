"""Render the exact system prompt and tool definitions a frozen build sends.

    benchmark/.venv/bin/python render_prompt.py <frozen.html> <out-prefix> [--timeout 300] [--steps 150] [--v1]

Opens the build in Chromium, waits for its runtime (v2: Linux boot), applies the
harness's settings and writes <out-prefix>-system.txt and <out-prefix>-tools.json.
"""
import json, pathlib, sys, time
from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(line_buffering=True)
app, out = pathlib.Path(sys.argv[1]).resolve(), sys.argv[2]
arg = lambda n, d: sys.argv[sys.argv.index(n) + 1] if n in sys.argv else d
V1 = "--v1" in sys.argv
with sync_playwright() as pw:
    b = pw.chromium.launch(args=["--enable-features=WebAssemblyJSPromiseIntegration"])
    page = b.new_page()
    page.goto(app.as_uri())
    print("waiting for the runtime …")
    t0 = time.time()
    while page.evaluate("() => (typeof PY !== 'undefined' && PY.state) || ''") not in ("idle", "ready"):
        if time.time() - t0 > 180:
            sys.exit("runtime didn't start: " + str(page.evaluate("() => typeof PY !== 'undefined' && PY.state")))
        time.sleep(0.5)
    page.click("#settingsBtn")
    page.fill("#settingTimeout", arg("--timeout", "300"))
    page.fill("#settingStepLimit", arg("--steps", "150"))
    page.click("#settingSave")
    system = page.evaluate("() => systemPromptFor('tools')")
    tools = page.evaluate("() => agentToolDefs()")
    pathlib.Path(out + "-system.txt").write_text(system)
    pathlib.Path(out + "-tools.json").write_text(json.dumps(tools, indent=2, ensure_ascii=False))
    print(f"wrote {out}-system.txt ({len(system)} chars) and {out}-tools.json ({len(tools)} tools)")
    b.close()
