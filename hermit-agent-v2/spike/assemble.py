#!/usr/bin/env python3
"""Assemble the unkernel spike: a served site and one self-contained HTML file.

    python3 assemble.py [--layer py|sci|sci-pyc]

Writes, under $SPIKE_CACHE (default ~/.cache/hermit-agent-v2-spike):
  site-<layer>/         runner.html, guest-worker.js, assets/ (served mode)
  single-<layer>.html     everything inlined, gzip+base64 (works from file://)

Pinned: the unkernel npm package and its release's alpine.erofs, the same
version tabc pins (nix/unkernel.nix). Run build_rootfs.py first.
"""
import argparse
import base64
import gzip
import hashlib
import io
import os
import re
import shutil
import sys
import tarfile
import urllib.request
from pathlib import Path

sys.stdout.reconfigure(line_buffering=True)

HERE = Path(__file__).resolve().parent
CACHE = Path(os.environ.get("SPIKE_CACHE", Path.home() / ".cache" / "hermit-agent-v2-spike"))

UNKERNEL = "0.2.0-261125-cec0a49"
NPM_URL = f"https://registry.npmjs.org/unkernel/-/unkernel-{UNKERNEL}.tgz"
ALPINE_URL = f"https://github.com/pithings/unkernel/releases/download/v{UNKERNEL}/alpine.erofs"
ALPINE_SHA256 = "157970a4f9b9a1edd89efea3fbe30a2c659e7c9c4c3b9edb3eacc7d725d7d8bb"


def fetch(url, dest):
    if not dest.exists():
        print(f"get {url}")
        tmp = dest.with_suffix(dest.suffix + ".part")
        with urllib.request.urlopen(url) as r, open(tmp, "wb") as f:
            shutil.copyfileobj(r, f)
        tmp.rename(dest)
    return dest.read_bytes()


def _export_map(stmt):
    """`export { a, b as c };` -> "a: a, c: b" (an object literal's body)."""
    inner = stmt[stmt.index("{") + 1:stmt.rindex("}")]
    pairs = []
    for item in inner.split(","):
        item = item.strip()
        if not item:
            continue
        local, _, name = item.partition(" as ")
        pairs.append(f"{(name or local).strip()}: {local.strip()}")
    return ", ".join(pairs)


def classic_sdk(core, web):
    """unkernel's two ES modules as one classic script that sets self.unkernel.

    Chromium on a file:// page starts no module worker from a blob URL, and a
    classic worker there can neither import() nor importScripts() one: the
    worker's whole code has to be in its own blob. So the build undoes the
    module syntax: each module becomes an IIFE, core's export list its return
    value, web's import list a destructuring of it, and import.meta.url a
    dummy base (only used to find files next to the SDK, which a single
    file passes as bytes instead).
    """
    core = core.decode()
    web = web.decode()
    core_lines = core.rstrip().split("\n")
    if not core_lines[-1].startswith("export {"):
        sys.exit("core.mjs: no trailing export list (SDK layout changed)")
    core_body = "\n".join(core_lines[:-1])
    web_lines = web.rstrip().split("\n")
    if not (web_lines[0].startswith("import {") and web_lines[0].rstrip().endswith('from "./_chunks/core.mjs";')):
        sys.exit("web.mjs: first line is not the core import (SDK layout changed)")
    if not web_lines[-1].startswith("export {"):
        sys.exit("web.mjs: no trailing export list (SDK layout changed)")
    imports = web_lines[0][web_lines[0].index("{") + 1:web_lines[0].index("}")]
    destructure = ", ".join(
        (f"{a.strip()}: {b.strip()}" if b else a.strip())
        for a, _, b in (i.strip().partition(" as ") for i in imports.split(",") if i.strip()))
    web_body = "\n".join(web_lines[1:-1])
    for name, body in (("core", core_body), ("web", web_body)):
        if re.search(r"^\s*(import\s*[{*\"']|export\s*[{*]|export\s+(default|const|let|var|function|class)\b)", body, re.M):
            sys.exit(f"{name}: module syntax left after conversion")
    # A blob: URL is no base for "./x" (new URL throws), so the SDK gets a
    # stand-in base it never fetches from: every file comes as bytes.
    meta = '"https://unkernel.invalid/"'
    core_body = core_body.replace("import.meta.url", meta)
    web_body = web_body.replace("import.meta.url", meta)
    return (f"const __unkernelCore = (() => {{\n{core_body}\nreturn {{ {_export_map(core_lines[-1])} }};\n}})();\n"
            f"self.unkernel = (() => {{\nconst {{ {destructure} }} = __unkernelCore;\n{web_body}\n"
            f"return {{ {_export_map(web_lines[-1])} }};\n}})();\n")


def npm_integrity():
    import json
    with urllib.request.urlopen(f"https://registry.npmjs.org/unkernel/{UNKERNEL}") as r:
        return json.load(r)["dist"]["integrity"]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--layer", default="py", help="pylayer-<LAYER>.erofs (or .ext4) in the cache")
    args = ap.parse_args()
    CACHE.mkdir(parents=True, exist_ok=True)

    tgz = fetch(NPM_URL, CACHE / f"unkernel-{UNKERNEL}.tgz")
    integrity = npm_integrity()
    algo, want = integrity.split("-", 1)
    got = base64.b64encode(hashlib.new(algo, tgz).digest()).decode()
    if got != want:
        sys.exit(f"unkernel tarball: {algo} mismatch")
    alpine = fetch(ALPINE_URL, CACHE / f"alpine-{UNKERNEL}.erofs")
    if hashlib.sha256(alpine).hexdigest() != ALPINE_SHA256:
        sys.exit("alpine.erofs: sha256 mismatch")
    layer_path = next(p for p in [CACHE / f"pylayer-{args.layer}.erofs", CACHE / f"pylayer-{args.layer}.ext4"] if p.exists())
    print(f"layer: {layer_path.name}")
    layer = layer_path.read_bytes()

    files = {}
    with tarfile.open(fileobj=io.BytesIO(tgz)) as t:
        for name in ["dist/web.mjs", "dist/_chunks/core.mjs", "dist/unkernel.wasm",
                     "LICENSE", "LICENSE-MIT", "THIRD-PARTY.md"]:
            files[name] = t.extractfile("package/" + name).read()

    site = CACHE / f"site-{args.layer}"
    if site.exists():
        shutil.rmtree(site)
    (site / "assets/sdk/_chunks").mkdir(parents=True)
    shutil.copy(HERE / "runner.html", site / "runner.html")
    shutil.copy(HERE / "guest-worker.js", site / "guest-worker.js")
    (site / "assets/sdk/web.mjs").write_bytes(files["dist/web.mjs"])
    (site / "assets/sdk/_chunks/core.mjs").write_bytes(files["dist/_chunks/core.mjs"])
    (site / "assets/unkernel.wasm").write_bytes(files["dist/unkernel.wasm"])
    (site / "assets/alpine.erofs").write_bytes(alpine)
    (site / "assets/pylayer.img").write_bytes(layer)
    print(f"site: {site}")

    def tag(id_, data):
        b64 = base64.b64encode(gzip.compress(data, 9)).decode()
        return f'<script type="application/gzip-base64" id="asset-{id_}">{b64}</script>\n'

    assets = "".join([
        tag("worker", (classic_sdk(files["dist/_chunks/core.mjs"], files["dist/web.mjs"])
                       + (HERE / "guest-worker.js").read_text()).encode()),
        tag("kernel", files["dist/unkernel.wasm"]),
        tag("distro", alpine),
        tag("layer", layer),
    ])
    # The kernel is GPL-2.0, the SDK MIT: their notices travel with the file.
    notices = ("<!-- unkernel " + UNKERNEL + ": SDK MIT, kernel and base GPL-2.0-only; "
               "Alpine packages keep their own licenses. Full texts: THIRD-PARTY.md in the npm package. -->\n")
    html = (HERE / "runner.html").read_text().replace("<!--ASSETS-->", notices + assets)
    out = CACHE / f"single-{args.layer}.html"
    out.write_text(html)
    print(f"single file: {out} ({out.stat().st_size / 2**20:.1f} MiB)")


if __name__ == "__main__":
    main()
