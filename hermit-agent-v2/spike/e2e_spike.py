#!/usr/bin/env python3
"""Drive the unkernel spike in real browsers and record what works.

    ../../benchmark/.venv/bin/python e2e_spike.py [--layer py|sci|sci-pyc] [--only chromium-http,...]

Targets: chromium over http (not cross-origin isolated, like GitHub Pages),
chromium over http with COOP/COEP (isolated: SMP possible), chromium on the
single file from file://, firefox on the single file from file://.
Results: $SPIKE_CACHE/results-<layer>-<targets>.json, and a summary on stdout.
"""
import argparse
import functools
import http.server
import json
import os
import sys
import threading
import time
from pathlib import Path

from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(line_buffering=True)
CACHE = Path(os.environ.get("SPIKE_CACHE", Path.home() / ".cache" / "hermit-agent-v2-spike"))

CHECKS_PY = [
    ("version", "import sys, platform; print(sys.version.split()[0], platform.machine())", 60000),
    ("warm_hello", "print('hi')", 60000),
    ("cpu_loop", "import time; t=time.perf_counter(); s=sum(i*i for i in range(2_000_000)); print(round(time.perf_counter()-t,3))", 120000),
    ("stdlib", "import sqlite3, ssl, json, csv, zipfile, hashlib, decimal, ctypes; c=sqlite3.connect(':memory:'); print(c.execute('select sqlite_version()').fetchone()[0], ssl.OPENSSL_VERSION)", 60000),
    ("subprocess", "import subprocess; print(subprocess.run(['sh','-c','echo forked; uname -m'],capture_output=True,text=True).stdout.strip())", 60000),
    ("threads", "import threading, queue; q=queue.Queue(); [threading.Thread(target=q.put,args=(i,)).start() for i in range(4)]; print(sorted(q.get() for _ in range(4)))", 60000),
    ("network_blocked", "import urllib.request\ntry:\n  urllib.request.urlopen('http://example.com', timeout=5); print('REACHED')\nexcept Exception as e: print('blocked:', type(e).__name__, e)", 60000),
    ("raw_socket_blocked", "import socket\ntry:\n  s=socket.create_connection(('1.1.1.1',80),timeout=5); print('REACHED')\nexcept Exception as e: print('blocked:', type(e).__name__, e)", 60000),
]

CHECKS_SCI = [
    ("numpy", "import time; t=time.perf_counter(); import numpy as np; a=np.random.rand(500,500); print(np.__version__, int((a@a).sum()>0), round(time.perf_counter()-t,2))", 300000),
    ("pandas", "import time; t=time.perf_counter(); import pandas as pd; df=pd.read_csv('/work/data.csv'); print(pd.__version__, df['x'].sum(), round(time.perf_counter()-t,2))", 300000),
    ("matplotlib", "import time; t=time.perf_counter(); import matplotlib; matplotlib.use('Agg'); import matplotlib.pyplot as plt; plt.plot([1,2,3]); plt.savefig('/work/fig.png'); print(matplotlib.__version__, round(time.perf_counter()-t,2))", 300000),
]


class Handler(http.server.SimpleHTTPRequestHandler):
    isolate = False

    def end_headers(self):
        if self.isolate:
            self.send_header("Cross-Origin-Opener-Policy", "same-origin")
            self.send_header("Cross-Origin-Embedder-Policy", "require-corp")
        super().end_headers()

    def log_message(self, *a):
        pass


def serve(root, isolate):
    handler = type("H", (Handler,), {"isolate": isolate})
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(handler, directory=str(root)))
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv


def run_target(pw, name, url, sci, mem):
    browser_name = name.split("-")[0]
    print(f"[{name}] launch {browser_name}")
    opts = {}
    if browser_name == "firefox" and os.environ.get("FF_JSPI"):
        # Firefox before 153 has JSPI behind a pref.
        opts["firefox_user_prefs"] = {"javascript.options.wasm_js_promise_integration": True}
    browser = getattr(pw, browser_name).launch(**opts)
    page = browser.new_page()
    logs = []
    page.on("console", lambda m: logs.append(m.text))
    page.on("pageerror", lambda e: logs.append("pageerror: " + str(e)))
    out = {"target": name, "url": url.split("?")[0], "browser": browser.version, "checks": {}}
    try:
        page.goto(url)
        print(f"[{name}] boot")
        t = time.time()
        out["boot"] = page.evaluate(f"spike.boot({{memoryMiB: {mem}}})")
        print(f"[{name}] booted: {out['boot']['totalMs']} ms total, kernel {out['boot']['kernelMs']}, "
              f"setup {out['boot']['setupMs']}, cpus {out['boot'].get('cpus')}, coi {out['boot'].get('crossOriginIsolated')}")

        page.evaluate("spike.put('/data.csv', 'x,y\\n1,2\\n3,4\\n5,6\\n')")
        checks = CHECKS_PY + (CHECKS_SCI if sci else [])
        for key, code, timeout in checks:
            print(f"[{name}] {key}")
            r = page.evaluate("([c, t]) => spike.python(c, {timeoutMs: t})", [code, timeout])
            out["checks"][key] = r
            text = (r.get("stdout") or "").strip() or (r.get("stderr") or "").strip()[-300:] or r.get("error")
            print(f"[{name}]   -> exit {r.get('exitCode')} {r['ms']} ms: {text}")

        print(f"[{name}] files")
        r = page.evaluate("""async () => {
            const w = await spike.python("import csv\\nrows=list(csv.DictReader(open('/work/data.csv')))\\nopen('/work/out.txt','w').write(str(sum(int(r['x']) for r in rows)))\\nimport os; os.makedirs('/work/sub', exist_ok=True); os.remove('/work/data.csv')");
            return { run: w, out: await spike.get('/out.txt'), list: (await spike.list('/')).names };
        }""")
        out["checks"]["files"] = r
        print(f"[{name}]   -> out.txt={r['out']!r} list={r['list']} changes={r['run']['changes']}")

        print(f"[{name}] timeout (infinite loop, 3 s)")
        r = page.evaluate("spike.python('while True: pass', {timeoutMs: 3000})")
        out["checks"]["timeout"] = r
        print(f"[{name}]   -> {r.get('error') or r.get('exitCode')} after {r['ms']} ms")
        r = page.evaluate("spike.python('print(\"alive after kill\")', {timeoutMs: 30000})")
        out["checks"]["after_timeout"] = r
        print(f"[{name}]   -> {(r.get('stdout') or r.get('error') or '').strip()} {r['ms']} ms")

        print(f"[{name}] persistent interpreter")
        steps = [
            ("repl_define", "x = 41; import json", 60000),
            ("repl_state", "print(x + 1)", 60000),
            ("repl_cpu_loop", CHECKS_PY[2][1], 120000),
            ("repl_stdlib", CHECKS_PY[3][1], 60000),
            ("repl_stdlib_again", CHECKS_PY[3][1], 60000),
            ("repl_interrupt", "while True: pass", 3000),
            ("repl_after_interrupt", "print('x still', x)", 60000),
            ("repl_sigint_ignored", "import signal; signal.signal(signal.SIGINT, signal.SIG_IGN)\nwhile True: pass", 3000),
            ("repl_after_kill", "print('fresh interpreter', 'x' in globals())", 60000),
        ] + ([
            ("repl_numpy", CHECKS_SCI[0][1], 300000),
            ("repl_numpy_again", "a = np.ones((300,300)); print(float((a@a).sum()))", 60000),
            ("repl_pandas", CHECKS_SCI[1][1].replace("/work/data.csv", "/work/sub/../out.txt").replace("df['x'].sum()", "len(df.columns)"), 300000),
            ("repl_matplotlib", CHECKS_SCI[2][1], 300000),
        ] if sci else [])
        for key, code, timeout in steps:
            r = page.evaluate("([c, t]) => spike.repl(c, {timeoutMs: t})", [code, timeout])
            out["checks"][key] = r
            text = (r.get("stdout") or "").strip() or (r.get("stderr") or "").strip()[-200:] or r.get("error")
            print(f"[{name}]   {key}: {r['ms']} ms fresh={r.get('fresh')} int={r.get('interrupted')}: {text}")

        r = page.evaluate("spike.stats()")
        st = r["stats"]
        out["stats"] = st
        print(f"[{name}] stats keys: {list(st)[:12]}")
        out["wall_s"] = round(time.time() - t, 1)
    except Exception as e:
        out["fatal"] = str(e)[:2000]
        print(f"[{name}] FATAL: {str(e)[:600]}")
    out["console"] = logs[-40:]
    try:
        out["heap"] = page.evaluate("performance.memory ? performance.memory.usedJSHeapSize : null")
    except Exception:
        pass
    browser.close()
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--layer", default="py")
    ap.add_argument("--only", default="")
    ap.add_argument("--mem", type=int, default=1024)
    args = ap.parse_args()
    sci = args.layer.startswith("sci")
    site = CACHE / f"site-{args.layer}"
    single = CACHE / f"single-{args.layer}.html"
    plain = serve(site, False)
    iso = serve(site, True)
    targets = {
        "chromium-http": f"http://127.0.0.1:{plain.server_port}/runner.html",
        "chromium-http-coi": f"http://127.0.0.1:{iso.server_port}/runner.html",
        "chromium-file": single.as_uri(),
        "firefox-file": single.as_uri(),
        "firefox-http": f"http://127.0.0.1:{plain.server_port}/runner.html",
    }
    only = [t for t in args.only.split(",") if t] or list(targets)
    results = []
    with sync_playwright() as pw:
        for name in only:
            results.append(run_target(pw, name, targets[name], sci, args.mem))
    dest = CACHE / f"results-{args.layer}-{"+".join(only)}.json"
    dest.write_text(json.dumps(results, indent=1))
    print(f"results: {dest}")


if __name__ == "__main__":
    main()
