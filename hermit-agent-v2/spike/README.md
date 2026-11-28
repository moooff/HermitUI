# hermit-agent-v2 spike: Linux in the tab (unkernel)

Feasibility test for a hermit-agent v2 that runs the agent's code on a real
Linux kernel in the browser tab instead of Pyodide. Findings and the open
decisions: [../../reports/hermit-agent-v2-unkernel.md](../../reports/hermit-agent-v2-unkernel.md).

tabc (fzakaria/tabc) was the starting point. It is an OCI runtime whose
host side (a Go supervisor that starts headless Chromium) cannot ship in a
single HTML file, but its page (`page/guest.js`) shows how to drive the
engine underneath, [unkernel](https://github.com/pithings/unkernel): Linux
compiled to WebAssembly, running unmodified aarch64 programs. The spike uses
unkernel directly, the way tabc's page does.

## Files

| File | What it does |
|---|---|
| `build_rootfs.py` | Resolves Alpine 3.24 aarch64 packages (python3, optionally numpy/pandas/matplotlib, pip, their `-pyc`) from APKINDEX, extracts them under fakeroot, packs an erofs (zstd) or ext4 layer |
| `assemble.py` | Pins unkernel 0.2.0-261125-cec0a49 (npm integrity, Alpine image sha256), writes a served site and one self-contained HTML file; converts the SDK's ES modules to one classic worker script |
| `guest-worker.js` | The worker: boots the kernel from bytes, lays the Python layer over `/usr`, mounts a MemoryFs at `/work`, runs programs (`exec`) or a persistent interpreter (`repl`), optional PyPI-only network |
| `runner.html` | Page and test API (`window.spike`) |
| `e2e_spike.py` | Playwright checks on Chromium/Firefox, http, http with COOP/COEP, file:// |
| `e2e_pip.py` | `pip install` from PyPI inside the guest through the page's `fetch()` |
| `import_set.py` | Runs a pandas/matplotlib workload, records the modules and libraries it loads, estimates what trimming saves (the trimmed images in the report were then built by hand from its JSON) |
| `pyodide_baseline.py` | The same checks on Pyodide 0.29.5 (v1), from `../../hermit-agent/libs/` |

## Run

Big files live outside the repo (the Windows 9p mount cannot hold owners or
times): `$SPIKE_CACHE`, default `~/.cache/hermit-agent-v2-spike`.

```bash
python3 build_rootfs.py --set py --pyc          # or --set sci / pip, --format ext4
python3 assemble.py --layer py-pyc              # site-py-pyc/ and single-py-pyc.html
../../benchmark/.venv/bin/python -W ignore e2e_spike.py --layer py-pyc
FF_JSPI=1 ../../benchmark/.venv/bin/python -W ignore e2e_spike.py --layer py-pyc --only firefox-file
../../benchmark/.venv/bin/python -W ignore e2e_pip.py --layer pip-pyc
../../benchmark/.venv/bin/python -W ignore pyodide_baseline.py
```

erofs needs `mkfs.erofs`, which is not installed here; the spike unpacked
Ubuntu's `erofs-utils` and its libraries with `apt-get download` and
`dpkg-deb -x` into `$SPIKE_CACHE/tools/root` (no root needed).
