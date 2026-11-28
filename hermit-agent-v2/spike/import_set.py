#!/usr/bin/env python3
"""Which files of the scientific layer does a typical data task load?

    ../../benchmark/.venv/bin/python import_set.py [--layer sci-pyc]

Runs a pandas + matplotlib workload in the guest, lists the modules and
shared libraries it loaded, and computes what a layer would weigh that keeps
.pyc only for those modules (option A) or drops matplotlib (option B).
Writes $SPIKE_CACHE/import-set-<layer>.json.
"""
import argparse
import json
import os
import sys
from pathlib import Path

from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(line_buffering=True)
CACHE = Path(os.environ.get("SPIKE_CACHE", Path.home() / ".cache" / "hermit-agent-v2-spike"))

WORKLOAD = r"""
import sys, json, io
import numpy as np, pandas as pd
import matplotlib; matplotlib.use("Agg"); import matplotlib.pyplot as plt
df = pd.DataFrame({"city": ["a", "b", "a", "c"] * 50, "sales": np.arange(200.0)})
df.to_csv("/work/s.csv", index=False)
d = pd.read_csv("/work/s.csv")
g = d.groupby("city")["sales"].agg(["sum", "mean"]).sort_values("sum")
d["month"] = pd.date_range("2026-01-01", periods=len(d), freq="D").month
p = d.pivot_table(index="month", columns="city", values="sales", aggfunc="sum")
fig, ax = plt.subplots(); g["sum"].plot.bar(ax=ax); fig.savefig("/work/g.png")
d.describe().to_markdown if hasattr(d, "to_markdown") else None
files = sorted({m.__file__ for m in list(sys.modules.values()) if getattr(m, "__file__", None)})
libs = sorted({l.split()[-1] for l in open("/proc/self/maps") if ".so" in l})
print(json.dumps({"files": files, "libs": libs}))
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--layer", default="sci-pyc")
    args = ap.parse_args()
    url = (CACHE / f"single-{args.layer}.html").as_uri()
    with sync_playwright() as pw:
        b = pw.chromium.launch()
        p = b.new_page()
        p.goto(url)
        print("boot")
        p.evaluate("spike.boot({memoryMiB: 1024})")
        print("workload")
        r = p.evaluate("(c) => spike.python(c, {timeoutMs: 300000})", WORKLOAD)
        b.close()
    if r.get("exitCode") != 0:
        sys.exit(f"workload failed: {r.get('stderr', '')[-2000:]} {r.get('error')}")
    loaded = json.loads(r["stdout"].strip().splitlines()[-1])
    print(f"workload {r['ms']} ms, {len(loaded['files'])} module files, {len(loaded['libs'])} shared libs")

    stage = CACHE / f"stage-{args.layer}"
    used_py = {f for f in loaded["files"]}
    total = {"py": 0, "pyc": 0, "pyc_used": 0, "other": 0, "mpl_tree": 0}
    for root, _, names in os.walk(stage):
        for n in names:
            path = Path(root) / n
            if path.is_symlink():
                continue
            size = path.stat().st_size
            guest = "/" + str(path.relative_to(stage))
            in_mpl = any(x in guest for x in ("/site-packages/matplotlib", "/site-packages/fontTools",
                                              "/site-packages/PIL", "/site-packages/mpl_toolkits",
                                              "/site-packages/kiwisolver", "/site-packages/contourpy"))
            if in_mpl:
                total["mpl_tree"] += size
            if n.endswith(".pyc"):
                total["pyc"] += size
                src = guest.replace("/__pycache__", "").rsplit(".cpython-", 1)[0] + ".py"
                if src in used_py:
                    total["pyc_used"] += size
            elif n.endswith(".py"):
                total["py"] += size
            else:
                total["other"] += size
    mib = {k: round(v / 2**20, 1) for k, v in total.items()}
    print(f"raw MiB: {mib}")
    print(f"option A (all .py, .pyc only for loaded modules): drops {mib['pyc'] - mib['pyc_used']:.1f} MiB raw")
    print(f"option B (no matplotlib/fontTools/PIL/...): drops {mib['mpl_tree']:.1f} MiB raw")
    (CACHE / f"import-set-{args.layer}.json").write_text(json.dumps({"loaded": loaded, "sizes_mib": mib}, indent=1))


if __name__ == "__main__":
    main()
