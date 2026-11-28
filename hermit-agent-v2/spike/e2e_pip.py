#!/usr/bin/env python3
"""pip from PyPI inside the guest, through the page's fetch() (no proxy).

    ../../benchmark/.venv/bin/python e2e_pip.py [--layer pip-pyc] [--browser chromium]

Opens single-<layer>.html from file:// (Origin null, like a downloaded file)
with the pypi routes on, installs a pure-Python package and a binary
musllinux aarch64 wheel, uses them, and checks that other hosts stay out.
"""
import argparse
import json
import os
import sys
from pathlib import Path

from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(line_buffering=True)
CACHE = Path(os.environ.get("SPIKE_CACHE", Path.home() / ".cache" / "hermit-agent-v2-spike"))
PIP = "python3 -m pip install --break-system-packages --no-cache-dir --disable-pip-version-check " \
      "--index-url http://pypi/simple/ --trusted-host pypi --trusted-host files "

SIX = "http://files/packages/b7/ce/149a00dd41f10bc29e5921b496af8b574d8413afcd5e30dfa0ed46c2cc5e/six-1.17.0-py2.py3-none-any.whl"
STEPS = [
    ("raw_download", ["python3", "-c", f"import urllib.request, hashlib; r=urllib.request.urlopen('{SIX}'); b=r.read(); print(len(b), hashlib.sha256(b).hexdigest(), b[:8], dict(r.headers))"], 120000),
    ("pip_pure", ["sh", "-c", PIP + "six humanize 2>&1 | tail -3"], 300000),
    ("use_pure", ["python3", "-c", "import six, humanize; print(six.__version__, humanize.naturalsize(123456789))"], 60000),
    ("pip_binary", ["sh", "-c", PIP + "--only-binary=:all: msgpack 2>&1 | tail -3"], 300000),
    ("use_binary", ["python3", "-c", "import msgpack, sysconfig; print(msgpack.version, msgpack.unpackb(msgpack.packb({'a': 1})), sysconfig.get_platform())"], 60000),
    ("pip_numpy", ["sh", "-c", PIP + "--only-binary=:all: numpy 2>&1 | tail -2"], 600000),
    ("use_numpy", ["python3", "-c", "import time; t=time.perf_counter(); import numpy as np; print(np.__version__, np.show_runtime and 'ok', round(time.perf_counter()-t,2))"], 300000),
    ("other_host_blocked", ["python3", "-c", "import urllib.request\ntry:\n  urllib.request.urlopen('http://example.com', timeout=5); print('REACHED')\nexcept Exception as e: print('blocked:', e)"], 60000),
    ("https_blocked", ["python3", "-c", "import urllib.request\ntry:\n  urllib.request.urlopen('https://pypi.org/simple/', timeout=5); print('REACHED')\nexcept Exception as e: print('blocked:', e)"], 60000),
]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--layer", default="pip-pyc")
    ap.add_argument("--browser", default="chromium")
    args = ap.parse_args()
    url = (CACHE / f"single-{args.layer}.html").as_uri()
    out = {"layer": args.layer, "checks": {}}
    with sync_playwright() as pw:
        b = getattr(pw, args.browser).launch()
        p = b.new_page()
        requests = []
        p.on("request", lambda r: requests.append(r.url[:120]))
        p.goto(url)
        out["browser"] = b.version
        print(f"[pip] boot {args.browser} {b.version}")
        out["boot"] = p.evaluate("spike.boot({memoryMiB: 1024, pypi: true})")
        print(f"[pip]   -> {out['boot']['totalMs']} ms")
        only = [k for k in os.environ.get("PIP_STEPS", "").split(",") if k]
        for key, (file, *rest), timeout in STEPS:
            if only and key not in only:
                continue
            print(f"[pip] {key}")
            r = p.evaluate("([f, a, t]) => spike.exec(f, a, {timeoutMs: t})", [file, rest, timeout])
            out["checks"][key] = r
            text = ((r.get("stdout") or "") + (r.get("stderr") or "")).strip()[-400:] or r.get("error")
            print(f"[pip]   -> exit {r.get('exitCode')} {r['ms']} ms: {text}")
        out["netlog"] = p.evaluate("spike.netlog()")["lines"][-30:]
        out["page_requests"] = sorted({u.split("?")[0] for u in requests if not u.startswith(("file:", "blob:", "data:"))})[:40]
        print(f"[pip] page requests: {out['page_requests']}")
        b.close()
    (CACHE / f"results-pip-{args.browser}.json").write_text(json.dumps(out, indent=1))


if __name__ == "__main__":
    main()
