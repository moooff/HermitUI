"""Run shell commands in the frozen v2 guest, the same Linux the agent used.
    guest.py APP WORKSPACE_DIR CMDFILE [OUT_DIR]
Uploads WORKSPACE_DIR into /workspace, runs CMDFILE with bash (one step, 20 min limit),
prints the output and writes the files the step added or changed into OUT_DIR."""
import base64, pathlib, sys, time
from playwright.sync_api import sync_playwright
sys.stdout.reconfigure(line_buffering=True)
app, ws, cmd = sys.argv[1], pathlib.Path(sys.argv[2]), pathlib.Path(sys.argv[3]).read_text()
out = pathlib.Path(sys.argv[4]) if len(sys.argv) > 4 else None
items = [[str(f.relative_to(ws)), base64.b64encode(f.read_bytes()).decode()]
         for f in sorted(ws.rglob("*")) if f.is_file() and not str(f.relative_to(ws)).startswith(("build/", "dist/"))]
with sync_playwright() as pw:
    b = pw.chromium.launch(); page = b.new_page(); page.goto(pathlib.Path(app).resolve().as_uri())
    while page.evaluate("() => PY.state") != "idle": time.sleep(0.2)
    page.evaluate("""async (fs) => { await addUserFiles(fs.map(([p, b]) => ({ path: p, bytes: Uint8Array.from(atob(b), c => c.charCodeAt(0)) })), 'user'); }""", items)
    print(f"uploaded {len(items)} files; running", flush=True)
    t0 = time.time()
    r = page.evaluate("""async (c) => { const r = await runInWorker(c, { lang: 'sh', timeoutMs: 1200000, step: 1 });
        const files = {};
        for (const [p, v] of Object.entries(r.files || {})) if (v) files[p] = btoa(Array.from(v, x => String.fromCharCode(x)).join(''));
        return { status: r.status, output: r.output, files }; }""", cmd)
    print(r["output"])
    print(f"== status {r['status']}, {time.time() - t0:.0f} s, {len(r['files'])} files changed")
    if out:
        for p, data in r["files"].items():
            f = out / p; f.parent.mkdir(parents=True, exist_ok=True); f.write_bytes(base64.b64decode(data))
    b.close()
