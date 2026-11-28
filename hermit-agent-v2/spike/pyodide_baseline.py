#!/usr/bin/env python3
"""The same checks on Pyodide (what hermit-agent v1 runs), for comparison.

    ../../benchmark/.venv/bin/python pyodide_baseline.py [--browsers chromium,firefox]

Serves ../../hermit-agent/libs/pyodide-0.29.5 (v1's build cache) on loopback
and runs Pyodide in a worker of a page, like v1 does.
"""
import argparse
import functools
import http.server
import json
import os
import sys
import tempfile
import threading
from pathlib import Path

from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(line_buffering=True)
HERE = Path(__file__).resolve().parent
PYODIDE = HERE.parent.parent / "hermit-agent" / "libs" / "pyodide-0.29.5"
CACHE = Path(os.environ.get("SPIKE_CACHE", Path.home() / ".cache" / "hermit-agent-v2-spike"))

CHECKS = [
    ("version", "import sys, platform; print(sys.version.split()[0], platform.machine())"),
    ("warm_hello", "print('hi')"),
    ("cpu_loop", "import time; t=time.perf_counter(); s=sum(i*i for i in range(2_000_000)); print(round(time.perf_counter()-t,3))"),
    ("stdlib", "import sqlite3, json, csv, zipfile, hashlib, decimal; c=sqlite3.connect(':memory:'); print(c.execute('select sqlite_version()').fetchone()[0])"),
    ("subprocess", "import subprocess\ntry:\n  print(subprocess.run(['sh','-c','echo forked'],capture_output=True,text=True).stdout.strip())\nexcept Exception as e: print('no:', type(e).__name__, e)"),
    ("threads", "import threading\ntry:\n  t=threading.Thread(target=print,args=('thread ran',)); t.start(); t.join()\nexcept Exception as e: print('no:', type(e).__name__, e)"),
    ("numpy", "import time; t=time.perf_counter(); import numpy as np; a=np.random.rand(500,500); print(np.__version__, int((a@a).sum()>0), round(time.perf_counter()-t,2))"),
    ("pandas", "import time, io; t=time.perf_counter(); import pandas as pd; df=pd.read_csv(io.StringIO('x,y\\n1,2\\n3,4\\n5,6\\n')); print(pd.__version__, df['x'].sum(), round(time.perf_counter()-t,2))"),
    ("matplotlib", "import time; t=time.perf_counter(); import matplotlib; matplotlib.use('Agg'); import matplotlib.pyplot as plt; plt.plot([1,2,3]); plt.savefig('/tmp/fig.png'); print(matplotlib.__version__, round(time.perf_counter()-t,2))"),
]

WORKER = """
importScripts('pyodide/pyodide.js');
let py;
onmessage = async ({ data }) => {
  const t0 = performance.now();
  try {
    if (data.t === 'boot') {
      py = await loadPyodide({ indexURL: new URL('pyodide/', location.href).href });
      postMessage({ ms: Math.round(performance.now() - t0) });
    } else if (data.t === 'load') {
      await py.loadPackage(data.pkgs);
      postMessage({ ms: Math.round(performance.now() - t0) });
    } else {
      let out = '';
      py.setStdout({ batched: (s) => { out += s + '\\n'; } });
      py.setStderr({ batched: (s) => { out += s + '\\n'; } });
      await py.runPythonAsync(data.code);
      postMessage({ ms: Math.round(performance.now() - t0), out });
    }
  } catch (e) { postMessage({ ms: Math.round(performance.now() - t0), out: 'ERR ' + e }); }
};
"""

PAGE = """<!doctype html><meta charset=utf-8><script>
const w = new Worker('worker.js');
window.call = (msg) => new Promise((r) => { w.onmessage = (e) => r(e.data); w.postMessage(msg); });
</script>"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--browsers", default="chromium,firefox")
    args = ap.parse_args()
    root = Path(tempfile.mkdtemp(prefix="pyodide-baseline-"))
    (root / "pyodide").symlink_to(PYODIDE)
    (root / "worker.js").write_text(WORKER)
    (root / "index.html").write_text(PAGE)
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), functools.partial(
        type("H", (http.server.SimpleHTTPRequestHandler,), {"log_message": lambda *a: None}), directory=str(root)))
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    url = f"http://127.0.0.1:{srv.server_port}/index.html"
    results = []
    with sync_playwright() as pw:
        for name in args.browsers.split(","):
            b = getattr(pw, name).launch()
            p = b.new_page()
            p.goto(url)
            res = {"target": f"pyodide-{name}", "browser": b.version, "checks": {}}
            print(f"[pyodide-{name}] boot")
            res["boot"] = p.evaluate("call({t: 'boot'})")
            print(f"[pyodide-{name}]   -> {res['boot']['ms']} ms")
            res["load_sci"] = p.evaluate("call({t: 'load', pkgs: ['numpy', 'pandas', 'matplotlib', 'sqlite3']})")
            print(f"[pyodide-{name}] loadPackage numpy pandas matplotlib sqlite3: {res['load_sci']['ms']} ms")
            for key, code in CHECKS:
                r = p.evaluate("(c) => call({t: 'run', code: c})", code)
                res["checks"][key] = r
                print(f"[pyodide-{name}] {key}: {r['ms']} ms: {r['out'].strip()[:200]}")
            results.append(res)
            b.close()
    (CACHE / "results-pyodide.json").write_text(json.dumps(results, indent=1))


if __name__ == "__main__":
    main()
