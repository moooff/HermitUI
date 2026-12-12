#!/usr/bin/env python3
"""Build HermitUI Agent v2: Linux in the tab, as one self-contained HTML file.

    python3 build.py                  # every build in BUILDS
    python3 build.py --only core      # one build (its set name, or wllama)
    python3 build.py --update-lock    # re-resolve the Alpine packages, rewrite layer.lock.json
    python3 build.py --refresh        # re-download the cached CDN libraries

Reads src/ (index.html, style.css, script.js, worker.js, favicon.svg) and writes
dist/hermit-agent-v2.html (and the other BUILDS). Each file carries:

- only in dist/hermit-agent-v2-wllama.html: the @wllama blocks of src/ and the wllama
  engine (llama.cpp in WebAssembly, npm tarball pinned by WLLAMA_INTEGRITY), so a GGUF
  runs in the tab (DESIGN.md §11); every other build strips those blocks;

- the CDN libraries and the Inter font (verified against the SRI pins in src/index.html),
  as in v1;
- unkernel (Linux compiled to WebAssembly, https://github.com/pithings/unkernel), pinned
  by version and npm integrity: its kernel (unkernel.wasm), its release's Alpine image
  (alpine.erofs, sha256-pinned) and its SDK, converted from two ES modules into one
  classic script (classic_sdk: Chromium on file:// starts no module worker from a blob);
- our layer: Alpine aarch64 packages (Python 3.14 with bytecode, pip, shell tools, a C
  compiler, the build's Python libraries), resolved from APKINDEX into layer.lock.json
  (name, version, sha256 per package), unpacked and packed as one zstd erofs image.

The big assets go into non-script <script> blocks as gzip + base64; the worker inflates
them (DESIGN.md §3). Downloads are cached outside the repo, in $HERMIT_V2_CACHE (default
~/.cache/hermit-agent-v2): the Windows 9p mount this repo lives on can't hold the owners,
modes and links an unpacked root file system needs. Needs `tar` and `mkfs.erofs`
($MKFS_EROFS, else PATH, else $HERMIT_V2_CACHE/tools/root, see README).
Like v1's build it fails loudly instead of writing a broken output.
"""
import base64
import gzip
import hashlib
import io
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tarfile
import urllib.request

sys.stdout.reconfigure(line_buffering=True)

ROOT = pathlib.Path(__file__).resolve().parent
SRC = ROOT / "src"
LIBS = ROOT / "libs"
DIST = ROOT / "dist"
LICENSES = ROOT / "licenses"
LOCK = ROOT / "layer.lock.json"
MANIFEST = LIBS / ".urls.json"
CACHE = pathlib.Path(os.environ.get("HERMIT_V2_CACHE", pathlib.Path.home() / ".cache" / "hermit-agent-v2"))
REFRESH = "--refresh" in sys.argv
UPDATE_LOCK = "--update-lock" in sys.argv
ONLY = sys.argv[sys.argv.index("--only") + 1] if "--only" in sys.argv else None

# ---- unkernel: the npm release this app was last tested with. Bump on purpose, then
# rerun tests/e2e_v2.py and compare its timings with the README's.
UNKERNEL = "0.3.0-261211-8c60aa6"
UNKERNEL_NPM = f"https://registry.npmjs.org/unkernel/-/unkernel-{UNKERNEL}.tgz"
UNKERNEL_INTEGRITY = "sha512-jT9F0JIsmmdXmi2217tgIWDaE5HtquEUkrlj8mhFLBdKhTqlXebkZUqVgoavG6YUThvKMOQB9dnZreEOrpn+8g=="
ALPINE_IMAGE = f"https://github.com/pithings/unkernel/releases/download/v{UNKERNEL}/alpine.erofs"
ALPINE_IMAGE_SHA256 = "562fe5903b78ff621cb06ba89c16a07a62eb951fbbad3a2873975a09541c28bc"
UNKERNEL_SOURCE = "https://github.com/pithings/unkernel/tree/8c60aa6"

# ---- wllama (llama.cpp compiled to WebAssembly) for the in-tab model build (DESIGN.md
# §11). The version lives in src/script.js (WLLAMA_CDN_BASE, used by the unbuilt source);
# the npm tarball of that version is pinned here by its integrity. Bump both together,
# then rerun tests/e2e_wllama.py.
WLLAMA_INTEGRITY = {"3.6.1": "sha512-v6cA0w6sHuaTLmUo9nSU37Sln+5YqZy/OGWp2dXWaR3ts26yLiMnKHGGbjdzQolPSPydPSKUlHHSKZgXK5Prkw=="}

# ---- Our layer: the branch of unkernel's alpine.erofs (Alpine 3.24.4).
BRANCH = "v3.24"
ARCH = "aarch64"
MIRROR = f"https://dl-cdn.alpinelinux.org/alpine/{BRANCH}"
REPOS = ["main", "community"]

# What every build has: the agent's Python and the Linux tools that make v2 worth it.
# unkernel's Alpine base has busybox (coreutils, grep, sed, awk, find, diff, patch, vi,
# wget); GNU versions would cost ~2 MB of the 70 MB budget.
CORE = [
    "python3", "py3-pip", "bash", "tree", "bc", "jq", "sqlite", "git", "make", "lua5.4",
    "tcc", "tcc-libs", "tcc-libs-static", "tcc-dev", "musl-dev",
    "py3-openpyxl", "py3-xlsxwriter", "py3-markdown", "py3-qrcode", "py3-tabulate",
    "py3-xmltodict", "py3-beautifulsoup4", "py3-defusedxml", "py3-pillow", "py3-yaml", "py3-jinja2",
    "py3-lxml", "py3-typing-extensions", "py3-six",
]
# Dependencies we leave out, by package (resolved names). py3-openpyxl declares pandas,
# numpy and lxml (its optional extras) but not et_xmlfile, which it needs to write a
# workbook (Alpine doesn't package it: WHEELS has it). git needs libcurl only for its
# http(s) helpers, and the guest has no network for them (PRUNE drops them). libmpdec++
# (the only user of libstdc++) isn't what Python's _decimal links. qrcode 8 doesn't
# import setuptools. seaborn needs scipy and statsmodels (30 MB of apks) only for a few
# statistics options; numpy, pandas and matplotlib are what it imports.
DEPS_DROP = {
    "py3-openpyxl": {"py3-pandas", "py3-numpy"},
    "git": {"libcurl"},
    "mpdecimal": {"libstdc++"},
    "py3-qrcode": {"py3-setuptools"},
    "py3-seaborn": {"py3-scipy", "py3-statsmodels"},
}
# Packages whose -pyc bytecode stays out: pip runs only in a step the user allowed the
# network for, so its 2 MB of bytecode was left out under the old 50 MB budget (pip then
# compiles itself on every run, which costs seconds). The budget is 70 MB now.
NO_PYC = {"py3-pip"}
# Files in the layer nothing here can use (globs under the stage). The static libc is
# 10 MiB and tcc links dynamically (musl's other .a files are 8-byte stubs that -lm and
# friends need); ensurepip's wheels duplicate py3-pip; git's network
# helpers need libcurl (DEPS_DROP); pydoc's topic index serves only help().
PRUNE = [
    "usr/lib/libc.a", "usr/lib/libmpdec++*", "usr/lib/python3.*/ensurepip/_bundled/*",
    "usr/lib/python3.*/pydoc_data/topics.py", "usr/lib/python3.*/pydoc_data/__pycache__/topics*",
    "usr/libexec/git-core/git-http-*", "usr/libexec/git-core/git-remote-http*", "usr/libexec/git-core/git-remote-ftp*",
    "usr/libexec/git-core/git-imap-send", "usr/share/man", "usr/share/doc", "usr/share/info",
    "usr/lib/python3.*/tkinter", "usr/lib/python3.*/turtledemo", "usr/lib/python3.*/turtle.py", "usr/lib/python3.*/__pycache__/turtle.*",
]
# Pure-Python libraries Alpine doesn't package, as pinned PyPI wheels (v1's
# BUNDLED_LIBRARIES pins), unpacked into the layer's site-packages the way pip would and
# compiled to hash-checked bytecode like Alpine's own -pyc packages.
WHEELS = [
    {"file": "et_xmlfile-2.0.0-py3-none-any.whl", "sha256": "7a91720bc756843502c3b7504c77b8fe44217c85c537d85037f0f536151b2caa", "url": "https://files.pythonhosted.org/packages/c1/8b/5fe2cc11fee489817272089c4203e679c63b570a5aaeb18d852ae3cbba6a/et_xmlfile-2.0.0-py3-none-any.whl"},
    {"file": "python_docx-1.2.0-py3-none-any.whl", "sha256": "3fd478f3250fbbbfd3b94fe1e985955737c145627498896a8a6bf81f4baf66c7", "url": "https://files.pythonhosted.org/packages/d0/00/1e03a4989fa5795da308cd774f05b704ace555a70f9bf9d3be057b680bcf/python_docx-1.2.0-py3-none-any.whl"},
    {"file": "python_pptx-1.0.2-py3-none-any.whl", "sha256": "160838e0b8565a8b1f67947675886e9fea18aa5e795db7ae531606d68e785cba", "url": "https://files.pythonhosted.org/packages/d9/4f/00be2196329ebbff56ce564aa94efb0fbc828d00de250b1980de1a34ab49/python_pptx-1.0.2-py3-none-any.whl"},
    {"file": "markdownify-1.2.3-py3-none-any.whl", "sha256": "a189a0bedfd14009030fde5f85bb6f77c56897cb839b5c25315dd7d4e3e290ba", "url": "https://files.pythonhosted.org/packages/04/10/fa543d484e8b1199243fe20eedd02cc5af050edebce98a7293a5773df592/markdownify-1.2.3-py3-none-any.whl"},
]
SETS = {
    "core": CORE,
    "sci": CORE + ["py3-numpy", "py3-pandas", "py3-matplotlib", "py3-seaborn"],
}
# Output file -> (size limit in MB or None, set, with the in-tab model). hermit-agent-v2.html
# stays below 70 MB (the owner's call, 2026-12-02; GitHub warns on a push above 50 MiB and
# refuses files above 100 MiB). The sci build is a release download (gitignored). Only
# the wllama build keeps the @wllama:start/@wllama:end blocks of src/ and embeds the engine.
BUILDS = {
    "hermit-agent-v2.html": (70, "core", False),
    "hermit-agent-v2-sci.html": (None, "sci", False),
    "hermit-agent-v2-wllama.html": (None, "core", True),
}
# Already in unkernel's Alpine image (or must come from it): never layered.
SKIP = {
    "musl", "busybox", "busybox-binsh", "alpine-baselayout", "alpine-baselayout-data",
    "alpine-keys", "alpine-release", "apk-tools", "libapk", "musl-utils", "scanelf",
    "ssl_client", "ca-certificates-bundle",
}
# The guest's pip: PyPI only, over the two names the worker answers with fetch()
# (worker.js pypiRoutes); the guest has no other network (DESIGN.md §5).
PIP_CONF = """[global]
index-url = http://pypi/simple
trusted-host = pypi files
disable-pip-version-check = true
no-cache-dir = true
"""

# The standalone file's policy: as v1's (DESIGN §10 there). 'wasm-unsafe-eval' also covers
# the kernel's JIT, which compiles guest code to wasm modules at run time.
STANDALONE_CSP = ("default-src 'none'; script-src 'unsafe-inline' 'wasm-unsafe-eval' blob:; "
                  "style-src 'unsafe-inline'; font-src data:; img-src blob: data:; "
                  "connect-src * blob: data:; worker-src blob:; base-uri 'none'; form-action 'none'")

CDN_TAGS = [
    ("marked.js", r'<script\s+src="(https://cdn\.jsdelivr\.net/npm/marked@[^"]+)"[^>]*></script>'),
    ("dompurify.js", r'<script\s+src="(https://cdn\.jsdelivr\.net/npm/dompurify@[^"]+)"[^>]*></script>'),
    ("highlight.css", r'<link\s+rel="stylesheet"\s+href="(https://cdnjs\.cloudflare\.com/ajax/libs/highlight\.js/[^"]+)"[^>]*>'),
    ("highlight.js", r'<script\s+src="(https://cdnjs\.cloudflare\.com/ajax/libs/highlight\.js/[^"]+)"[^>]*></script>'),
    ("inter.css", r'<link\s+href="(https://fonts\.googleapis\.com/css2[^"]+)"\s+rel="stylesheet"\s*>'),
    ("xterm.css", r'<link\s+rel="stylesheet"\s+href="(https://cdn\.jsdelivr\.net/npm/@xterm/xterm@[^"]+\.css)"[^>]*>'),
    ("xterm.js", r'<script\s+src="(https://cdn\.jsdelivr\.net/npm/@xterm/xterm@[^"]+\.js)"[^>]*></script>'),
    ("addon-fit.js", r'<script\s+src="(https://cdn\.jsdelivr\.net/npm/@xterm/addon-fit@[^"]+)"[^>]*></script>'),
]
BROWSER_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
              "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")


def fail(msg):
    print("❌ " + msg)
    sys.exit(1)


def fetch(url, headers=None):
    req = urllib.request.Request(url, headers=headers or {})
    try:
        with urllib.request.urlopen(req, timeout=300) as r:
            return r.read()
    except Exception as e:
        fail(f"Failed to fetch {url}: {e}")


def cache_file(url, dest):
    """The bytes at url, downloaded once into the cache."""
    if not dest.exists():
        print(f"  -> fetching {url}")
        dest.parent.mkdir(parents=True, exist_ok=True)
        tmp = dest.with_name(dest.name + ".part")
        tmp.write_bytes(fetch(url))
        tmp.rename(dest)
    return dest.read_bytes()


def escape_script_close(js):
    return re.sub(r'</(script)', r'<\\/\1', js, flags=re.IGNORECASE)


def replace_once(text, old, new, what):
    if text.count(old) != 1:
        fail(f"{what}: expected exactly one match in src/index.html, found {text.count(old)}.")
    return text.replace(old, new)


# ---------- unkernel ----------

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

    Chromium on a file:// page starts no module worker from a blob URL, and a classic
    worker there can neither import() nor importScripts() one: the worker's whole code has
    to be in its own blob. So the build undoes the module syntax: each module becomes an
    IIFE, core's export list its return value, web's import list a destructuring of it,
    and import.meta.url a stand-in base (only used to find files next to the SDK, which
    this app passes as bytes instead). From the spike (spike/assemble.py).
    """
    core_lines = core.rstrip().split("\n")
    if not core_lines[-1].startswith("export {"):
        fail("unkernel core.mjs: no trailing export list (SDK layout changed)")
    core_body = "\n".join(core_lines[:-1])
    web_lines = web.rstrip().split("\n")
    if not (web_lines[0].startswith("import {") and web_lines[0].rstrip().endswith('from "./_chunks/core.mjs";')):
        fail("unkernel web.mjs: first line is not the core import (SDK layout changed)")
    if not web_lines[-1].startswith("export {"):
        fail("unkernel web.mjs: no trailing export list (SDK layout changed)")
    imports = web_lines[0][web_lines[0].index("{") + 1:web_lines[0].index("}")]
    destructure = ", ".join(
        (f"{a.strip()}: {b.strip()}" if b else a.strip())
        for a, _, b in (i.strip().partition(" as ") for i in imports.split(",") if i.strip()))
    web_body = "\n".join(web_lines[1:-1])
    for name, body in (("core", core_body), ("web", web_body)):
        if re.search(r"^\s*(import\s*[{*\"']|export\s*[{*]|export\s+(default|const|let|var|function|class)\b)", body, re.M):
            fail(f"unkernel {name}: module syntax left after conversion")
        if re.search(r"\bimport\s*\(", body):
            print(f"  -> note: unkernel {name} has a dynamic import() (0.3.0: the GL path and Tailscale, which this app doesn't use)")
    meta = '"https://unkernel.invalid/"'
    core_body = core_body.replace("import.meta.url", meta)
    web_body = web_body.replace("import.meta.url", meta)
    return (f"const __unkernelCore = (() => {{\n{core_body}\nreturn {{ {_export_map(core_lines[-1])} }};\n}})();\n"
            f"self.unkernel = (() => {{\nconst {{ {destructure} }} = __unkernelCore;\n{web_body}\n"
            f"return {{ {_export_map(web_lines[-1])} }};\n}})();\n")


def unkernel_files():
    tgz = cache_file(UNKERNEL_NPM, CACHE / f"unkernel-{UNKERNEL}.tgz")
    algo, want = UNKERNEL_INTEGRITY.split("-", 1)
    if base64.b64encode(hashlib.new(algo, tgz).digest()).decode() != want:
        fail(f"unkernel-{UNKERNEL}.tgz: {algo} mismatch against UNKERNEL_INTEGRITY.")
    files = {}
    with tarfile.open(fileobj=io.BytesIO(tgz)) as t:
        for name in ["dist/web.mjs", "dist/_chunks/core.mjs", "dist/unkernel.wasm", "LICENSE", "LICENSE-MIT", "THIRD-PARTY.md"]:
            files[name] = t.extractfile("package/" + name).read()
    alpine = cache_file(ALPINE_IMAGE, CACHE / f"alpine-{UNKERNEL}.erofs")
    if hashlib.sha256(alpine).hexdigest() != ALPINE_IMAGE_SHA256:
        fail("alpine.erofs: sha256 mismatch against ALPINE_IMAGE_SHA256.")
    files["alpine.erofs"] = alpine
    return files


def wllama_files(script_js):
    """The engine (esm/index.js, esm/wasm/wllama.wasm) and its licence, from the npm tarball
    of the version WLLAMA_CDN_BASE names, checked against WLLAMA_INTEGRITY."""
    m = re.search(r'const WLLAMA_CDN_BASE = "https://cdn\.jsdelivr\.net/npm/@wllama/wllama@([0-9.]+)/esm";', script_js)
    if not m:
        fail("WLLAMA_CDN_BASE not found in src/script.js (or not the pinned jsDelivr form).")
    version = m.group(1)
    if version not in WLLAMA_INTEGRITY:
        fail(f"wllama {version}: no pin in WLLAMA_INTEGRITY (build.py).")
    tgz = cache_file(f"https://registry.npmjs.org/@wllama/wllama/-/wllama-{version}.tgz", CACHE / f"wllama-{version}.tgz")
    algo, want = WLLAMA_INTEGRITY[version].split("-", 1)
    if base64.b64encode(hashlib.new(algo, tgz).digest()).decode() != want:
        fail(f"wllama-{version}.tgz: {algo} mismatch against WLLAMA_INTEGRITY.")
    files = {"version": version}
    with tarfile.open(fileobj=io.BytesIO(tgz)) as t:
        for name in ["esm/index.js", "esm/wasm/wllama.wasm", "LICENCE"]:
            files[name] = t.extractfile("package/" + name).read()
    return files


def strip_wllama(text, keep):
    """Drop (or, with keep, only check) the @wllama:start/@wllama:end blocks: HTML, CSS and
    JS comment forms, as the root build.py."""
    pairs = [("<!-- @wllama:start -->", "<!-- @wllama:end -->", r'[ \t]*<!-- @wllama:start -->.*?<!-- @wllama:end -->\n?'),
             ("/* @wllama:start */", "/* @wllama:end */", r'[ \t]*/\* @wllama:start \*/.*?/\* @wllama:end \*/\n?'),
             ("// @wllama:start", "// @wllama:end", r'[ \t]*// @wllama:start\n.*?// @wllama:end[^\n]*\n?')]
    for start, end, pattern in pairs:
        if text.count(start) != text.count(end):
            fail(f"Unbalanced wllama markers: {text.count(start)}x '{start}' vs {text.count(end)}x '{end}'.")
        if not keep:
            text = re.sub(pattern, "", text, flags=re.DOTALL)
    if not keep and "@wllama" in text:
        fail("Stripping the @wllama blocks left residue.")
    return text


# ---------- Alpine layer ----------

def load_index():
    pkgs, provides = {}, {}
    for repo in REPOS:
        dest = CACHE / f"APKINDEX-{repo}.tar.gz"
        if UPDATE_LOCK and dest.exists():
            dest.unlink()
        with tarfile.open(fileobj=io.BytesIO(cache_file(f"{MIRROR}/{repo}/{ARCH}/APKINDEX.tar.gz", dest))) as t:
            text = t.extractfile("APKINDEX").read().decode()
        for block in text.strip().split("\n\n"):
            rec = {}
            for line in block.splitlines():
                if len(line) > 2 and line[1] == ":":
                    rec.setdefault(line[0], []).append(line[2:])
            name = rec["P"][0]
            pkgs.setdefault(name, {
                "name": name, "version": rec["V"][0], "repo": repo,
                "deps": " ".join(rec.get("D", [])).split(), "license": rec.get("L", ["?"])[0],
                "url": rec.get("U", [""])[0], "origin": rec.get("o", [name])[0],
            })
            for p in " ".join(rec.get("p", [])).split():
                provides.setdefault(p.split("=")[0], name)
    return pkgs, provides


def resolve(roots, pkgs, provides):
    out, todo = {}, list(roots)
    while todo:
        dep = todo.pop()
        if dep.startswith("!"):
            continue
        base = re.split(r"[<>=~]", dep)[0]
        name = base if base in pkgs else provides.get(base)
        if name is None:
            fail(f"nothing in Alpine {BRANCH} provides {dep}")
        if name in out or name in SKIP:
            continue
        out[name] = pkgs[name]
        drop = DEPS_DROP.get(name, set())
        for d in pkgs[name]["deps"]:
            b = re.split(r"[<>=~]", d.lstrip("!"))[0]
            if (b if b in pkgs else provides.get(b)) not in drop:
                todo.append(d)
    return out


def update_lock():
    """Resolve every set (plus each package's -pyc, which holds its bytecode: without it
    the guest's user can't write __pycache__ under /usr and every start compiles the
    stdlib again) and pin each apk's sha256."""
    print("📥 Resolving Alpine packages")
    pkgs, provides = load_index()
    lock = {"alpine": BRANCH, "arch": ARCH, "sets": {}, "packages": {}}
    for set_name, roots in SETS.items():
        chosen = resolve(roots, pkgs, provides)
        # foo-pyc is often a stub that depends on the real bytecode (python3-pyc ->
        # python3-pycache-pyc0), so it is resolved like a root.
        chosen = resolve(roots + [n + "-pyc" for n in chosen if n + "-pyc" in pkgs and n not in NO_PYC], pkgs, provides)
        lock["sets"][set_name] = sorted(chosen)
        for name, p in chosen.items():
            if name not in lock["packages"]:
                data = cache_file(f"{MIRROR}/{p['repo']}/{ARCH}/{name}-{p['version']}.apk", CACHE / "apk" / f"{name}-{p['version']}.apk")
                lock["packages"][name] = {"version": p["version"], "repo": p["repo"], "license": p["license"],
                                          "origin": p["origin"], "url": p["url"], "sha256": hashlib.sha256(data).hexdigest()}
        print(f"  -> {set_name}: {len(chosen)} packages")
    lock["packages"] = dict(sorted(lock["packages"].items()))
    LOCK.write_text(json.dumps(lock, indent=1) + "\n")
    print(f"  ✅ {LOCK.name}")
    return lock


def mkfs_erofs():
    if os.environ.get("MKFS_EROFS"):
        return [os.environ["MKFS_EROFS"]], None
    if shutil.which("mkfs.erofs"):
        return [shutil.which("mkfs.erofs")], None
    local = CACHE / "tools" / "root"
    if (local / "usr/bin/mkfs.erofs").exists():
        return [str(local / "usr/bin/mkfs.erofs")], str(local / "usr/lib/x86_64-linux-gnu")
    fail("mkfs.erofs not found: install erofs-utils, set MKFS_EROFS, or unpack it into $HERMIT_V2_CACHE/tools/root (README).")


def site_packages_imports(stage):
    """Top-level import names in the layer's site-packages, and the distributions with
    their versions (from .dist-info), for the system prompt and the About box."""
    sp = next((stage / "usr/lib").glob("python3.*/site-packages"), None)
    if sp is None:
        fail("the layer has no site-packages")
    names, dists = set(), {}
    for e in sp.iterdir():
        n = e.name
        if n.endswith(".dist-info"):
            meta = (e / "METADATA").read_text(errors="replace") if (e / "METADATA").exists() else ""
            nm = re.search(r"^Name: (.+)$", meta, re.M)
            vm = re.search(r"^Version: (.+)$", meta, re.M)
            if nm and vm:
                dists[nm.group(1).strip()] = vm.group(1).strip()
            continue
        if n.startswith(("_", ".")) or n.endswith((".egg-info", ".pth", ".data")) or n == "__pycache__":
            continue
        if e.is_dir() and ((e / "__init__.py").exists() or any(e.glob("*.py"))):
            names.add(n)
        elif n.endswith(".py"):
            names.add(n[:-3])
        elif ".cpython-" in n and n.endswith(".so"):
            names.add(n.split(".")[0])
    names -= {"pip", "setuptools", "pkg_resources", "wheel"}
    return sorted(names, key=str.lower), dict(sorted(dists.items(), key=lambda kv: kv[0].lower()))


INSTALLED_TOPS = []


def install_wheel(data, w, sp):
    """Unpack a pinned wheel into site-packages as pip would: purelib/platlib data
    folders included, scripts and headers left out."""
    import zipfile
    if hashlib.sha256(data).hexdigest() != w["sha256"]:
        fail(f"{w['file']}: sha256 mismatch against WHEELS.")
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        for info in z.infolist():
            parts = info.filename.split("/")
            if parts[0].endswith(".data"):
                if len(parts) < 3 or parts[1] not in ("purelib", "platlib"):
                    continue
                parts = parts[2:]
            if info.is_dir() or not parts[-1] or ".." in parts or info.filename.startswith("/"):
                continue
            dest = sp.joinpath(*parts)
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(z.read(info))
            if len(parts) > 1 and not parts[0].endswith(".dist-info") and parts[0] not in INSTALLED_TOPS:
                INSTALLED_TOPS.append(parts[0])


def wheel_tops(sp):
    return [t for t in INSTALLED_TOPS if (sp / t).is_dir()]


def build_layer(set_name, lock):
    """The layer image for one set, from the apks the lock pins. Cached by its content
    key; returns (image bytes, layer manifest)."""
    names = lock["sets"].get(set_name)
    if names is None:
        fail(f"layer.lock.json has no set {set_name}: run with --update-lock.")
    want_roots = set(SETS[set_name])
    if not want_roots <= set(names):
        fail(f"layer.lock.json's set {set_name} lacks {', '.join(sorted(want_roots - set(names)))}: run with --update-lock.")
    pk = lock["packages"]
    key = hashlib.sha256(json.dumps([[n, pk[n]["sha256"]] for n in names] + [PIP_CONF, WHEELS, PRUNE, 4]).encode()).hexdigest()[:16]
    image = CACHE / f"layer-{set_name}-{key}.erofs"
    meta_path = image.with_suffix(".json")
    if image.exists() and meta_path.exists():
        print(f"  -> layer {set_name} (cached, {image.stat().st_size / 2**20:.1f} MiB)")
        return image.read_bytes(), json.loads(meta_path.read_text())
    apks = []
    for n in names:
        p = pk[n]
        data = cache_file(f"{MIRROR}/{p['repo']}/{ARCH}/{n}-{p['version']}.apk", CACHE / "apk" / f"{n}-{p['version']}.apk")
        if hashlib.sha256(data).hexdigest() != p["sha256"]:
            fail(f"{n}-{p['version']}.apk: sha256 mismatch against layer.lock.json.")
        apks.append(CACHE / "apk" / f"{n}-{p['version']}.apk")
    stage = CACHE / f"stage-{set_name}"
    if stage.exists():
        subprocess.run(["chmod", "-R", "u+w", str(stage)], check=False)
        shutil.rmtree(stage)
    stage.mkdir(parents=True)
    print(f"  -> unpacking {len(apks)} packages for {set_name}")
    # An apk is three gzip members (signature, control, data); GNU tar reads them as one
    # archive. The control files (.PKGINFO, install scripts) are dropped, so no package
    # script runs; mkfs.erofs --all-root makes every owner root.
    for a in apks:
        subprocess.run(["tar", "-xzf", str(a), "-C", str(stage), "--no-same-owner"], check=True, stderr=subprocess.DEVNULL)
    for junk in list(stage.glob(".PKGINFO")) + list(stage.glob(".SIGN.*")) + list(stage.glob(".pre-*")) + list(stage.glob(".post-*")) + list(stage.glob(".trigger")):
        junk.unlink()
    # pip installs into the user's site-packages (~/.local), not into the system's, and
    # the guest has no apk to manage it: drop the PEP 668 marker.
    for pattern in PRUNE:
        for f in stage.glob(pattern):
            if f.is_dir() and not f.is_symlink():
                shutil.rmtree(f)
            else:
                f.unlink()
    for marker in (stage / "usr/lib").glob("python3.*/EXTERNALLY-MANAGED"):
        marker.unlink()
    sp = next((stage / "usr/lib").glob("python3.*/site-packages"))
    for w in WHEELS:
        install_wheel(cache_file(w["url"], CACHE / "wheels" / w["file"]), w, sp)
    guest_py = sp.parent.name   # python3.14
    host_py = f"python{sys.version_info.major}.{sys.version_info.minor}"
    if host_py != guest_py:
        fail(f"the wheels' bytecode must be compiled by {guest_py} (the guest's), but this is {host_py}.")
    # Hash-checked like Alpine's -pyc packages: valid whatever the files' times are.
    subprocess.run([sys.executable, "-m", "compileall", "-q", "-j0", "--invalidation-mode", "checked-hash",
                    "-d", "/" + str(sp.relative_to(stage)), *[str(sp / t) for t in wheel_tops(sp)]], check=True)
    (stage / "etc").mkdir(exist_ok=True)
    (stage / "etc/pip.conf").write_text(PIP_CONF)
    imports, dists = site_packages_imports(stage)
    tools = sorted({p.name for d in ("usr/bin", "bin") if (stage / d).exists() for p in (stage / d).iterdir() if os.access(p, os.X_OK)})
    pyver = next((p.name for p in (stage / "usr/lib").glob("python3.*") if p.is_dir()), "python3")
    cmd, ld = mkfs_erofs()
    env = dict(os.environ, **({"LD_LIBRARY_PATH": ld} if ld else {}))
    image.unlink(missing_ok=True)
    print(f"  -> mkfs.erofs (zstd) for {set_name} …")
    # zstd as in unkernel's own alpine.erofs (its kernel lacks erofs lz4); 1 MiB physical
    # clusters compress best. Fixed time and UUID: the same packages give the same image.
    subprocess.run(cmd + ["-zzstd,level=19", "-C1048576", "-Efragments,dedupe,ztailpacking", "--all-root",
                          "-T0", "-U00000000-0000-0000-0000-000000000002", "-L", "hermitlayer", str(image), str(stage)],
                   check=True, env=env, stdout=subprocess.DEVNULL)
    meta = {"set": set_name, "key": key, "python": pyver.replace("python", "Python "), "imports": imports,
            "distributions": dists, "tools": tools, "packages": {n: pk[n]["version"] for n in names}}
    meta_path.write_text(json.dumps(meta, indent=1))
    print(f"  -> layer {set_name}: {image.stat().st_size / 2**20:.1f} MiB, {len(imports)} import names, {len(tools)} programs")
    return image.read_bytes(), meta


# ---------- Notices ----------

def third_party_notices(title, version, set_name, lock, unk, wl=None):
    """The notices one build carries (DESIGN.md §8): the page's libraries, unkernel's
    licenses and notices, and every Alpine package in the layer with its license and where
    its source is. The GPL-2.0 kernel and base ship inside the file, so the source pointer
    is part of the notice."""
    man = json.loads((LICENSES / "manifest.json").read_text(encoding="utf-8"))
    sections = []
    for e in man["core"]:
        body = [e["note"]] if e.get("note") else []
        for f in e.get("files", []):
            body.append((LICENSES / f).read_text(encoding="utf-8").strip())
        sections.append((f"{e['name']} ({e['license']})", "\n\n".join(body)))
    sections.append((f"unkernel {UNKERNEL} (MIT AND GPL-2.0-only)",
                     f"The kernel (unkernel.wasm), its Alpine base image (alpine.erofs) and the SDK in this file are the "
                     f"unmodified release files of unkernel {UNKERNEL} (npm package unkernel, GitHub release v{UNKERNEL}); the SDK's "
                     f"two ES modules were only rewritten into one classic script (build.py, classic_sdk). Corresponding source: "
                     f"{UNKERNEL_SOURCE} (https://github.com/pithings/unkernel). The texts below are the package's LICENSE, "
                     f"LICENSE-MIT and THIRD-PARTY.md."))
    for f in ["LICENSE", "LICENSE-MIT", "THIRD-PARTY.md"]:
        sections.append((f"unkernel {UNKERNEL}: {f}", unk[f].decode("utf-8", "replace").strip()))
    if wl:
        sections.append((f"wllama {wl['version']} (MIT), with llama.cpp (MIT)",
                         f"The in-tab inference engine is the unmodified esm/index.js and esm/wasm/wllama.wasm of the npm package "
                         f"@wllama/wllama {wl['version']} (https://github.com/ngxson/wllama), which compiles llama.cpp and ggml "
                         f"(https://github.com/ggml-org/llama.cpp) to WebAssembly. wllama's LICENCE, then llama.cpp's:\n\n"
                         + wl["LICENCE"].decode("utf-8", "replace").strip() + "\n\n"
                         + (LICENSES / "llama.cpp.txt").read_text(encoding="utf-8").strip()))
    pk = lock["packages"]
    rows = "\n".join(f"  {n} {pk[n]['version']} ({pk[n]['license']}) {pk[n]['url']}" for n in lock["sets"][set_name])
    sections.append((f"Alpine Linux {BRANCH} packages in the layer (each under its own license)",
                     f"The layer is these unmodified Alpine Linux {BRANCH} {ARCH} packages, unpacked into one erofs image, plus "
                     f"/etc/pip.conf. Each package's source and build recipe: https://gitlab.alpinelinux.org/alpine/aports "
                     f"(branch {BRANCH[1:]}-stable, by origin name); source archives are mirrored at "
                     f"https://distfiles.alpinelinux.org/distfiles/{BRANCH}/.\n\n{rows}"))
    import zipfile
    for w in WHEELS:
        with zipfile.ZipFile(io.BytesIO((CACHE / "wheels" / w["file"]).read_bytes())) as z:
            texts = [(n, z.read(n).decode("utf-8", "replace").strip()) for n in sorted(z.namelist())
                     if ".dist-info/" in n and re.search(r"(LICEN[CS]E|COPYING|NOTICE)", n.rsplit("/", 1)[-1], re.I)]
        if not texts:
            fail(f"{w['file']}: the wheel carries no license file; add its text to licenses/.")
        for n, t in texts:
            sections.append((f"{w['file']} (PyPI wheel in the layer): {n}", t))
    rule = "=" * 78
    head = (f"Third-party licenses: {title}, HermitUI Agent v2 v{version}\n\n"
            "HermitUI Agent is free software under the GNU Affero General Public License v3\n"
            "(https://github.com/moooff/HermitUI). This text holds the copyright notices and\n"
            "licenses of the third-party software inside it.\n\n"
            "Contents:\n" + "".join(f"  - {t}\n" for t, _ in sections))
    return head + "".join(f"\n{rule}\n{t}\n{rule}\n\n{b}\n" for t, b in sections)


def with_notices(html_text, notices):
    """The built page with its notices as a text/plain block before </body>."""
    notices = re.sub(r"</(script)", r"<\\/\1", notices, flags=re.I).replace("<!--", "<\\!--")
    block = f'<script type="text/plain" id="thirdPartyLicenses">\n{notices}</script>\n'
    i = html_text.rfind("</body>")
    if i < 0 or html_text[i:].strip() != "</body>\n</html>":
        fail("The built page doesn't end in </body></html>.")
    return html_text[:i] + block + html_text[i:]


def asset_tag(id_, data):
    b64 = base64.b64encode(gzip.compress(data, 9, mtime=0)).decode()
    return (f'<script type="application/x-hermit-asset" id="linux-{id_}" data-bytes="{len(data)}" '
            f'data-sha256="{hashlib.sha256(data).hexdigest()}">{b64}</script>\n')


# ---------- Main ----------

def main():
    LIBS.mkdir(exist_ok=True)
    DIST.mkdir(exist_ok=True)
    CACHE.mkdir(parents=True, exist_ok=True)
    manifest = {}
    if MANIFEST.exists():
        try:
            manifest = json.loads(MANIFEST.read_text())
        except Exception:
            manifest = {}

    html = (SRC / "index.html").read_text(encoding="utf-8")
    css = (SRC / "style.css").read_text(encoding="utf-8")
    worker_js = (SRC / "worker.js").read_text(encoding="utf-8")
    script_js = (SRC / "script.js").read_text(encoding="utf-8")
    integrity = dict(re.findall(r'(?:src|href)="(https://[^"]+)"[^>]*?integrity="(sha384-[^"]+)"', html))

    def cached(url, name, headers=None):
        path = LIBS / name
        if not REFRESH and manifest.get(name) == url and path.exists():
            data = path.read_bytes()
        else:
            print(f"  -> fetching {name} …")
            data = fetch(url, headers)
        if len(data) < 256:
            fail(f"{name}: implausibly small response ({len(data)} bytes) from {url}.")
        if url in integrity:
            digest = "sha384-" + base64.b64encode(hashlib.sha384(data).digest()).decode()
            if digest != integrity[url]:
                fail(f"{name}: sha384 mismatch against the SRI pin in src/index.html ({url}).")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        manifest[name] = url
        MANIFEST.write_text(json.dumps(manifest, indent=1))
        return data

    print("📥 Libraries")
    libs = {}
    for name, pattern in CDN_TAGS:
        m = re.search(pattern, html)
        if not m:
            fail(f"{name}: CDN tag not found in src/index.html.")
        headers = {"User-Agent": BROWSER_UA} if "fonts.googleapis.com" in m.group(1) else None
        libs[name] = cached(m.group(1), name if name != "inter.css" else "inter-google.css", headers=headers)
    inter_css = libs["inter.css"].decode()
    font_urls = sorted(set(re.findall(r'url\((https://[^)]+\.woff2)\)', inter_css)))
    if not font_urls:
        fail("No woff2 URLs in the Google Fonts CSS (format changed, or a stale cache: try --refresh).")
    for url in font_urls:
        data = cached(url, "fonts/" + url.rsplit("/", 1)[-1])
        inter_css = inter_css.replace(url, "data:font/woff2;base64," + base64.b64encode(data).decode())

    print(f"📥 unkernel {UNKERNEL}")
    unk = unkernel_files()
    sdk = classic_sdk(unk["dist/_chunks/core.mjs"].decode(), unk["dist/web.mjs"].decode())

    lock = update_lock() if UPDATE_LOCK or not LOCK.exists() else json.loads(LOCK.read_text())
    if not set(SETS) <= set(lock["sets"]):
        fail("layer.lock.json is missing a set in SETS: run with --update-lock.")

    if re.search(r'</style', css, re.IGNORECASE):
        fail("src/style.css contains a literal '</style'.")
    print("🔨 Assembling the page")
    out = html
    out, n = re.subn(r'(<meta http-equiv="Content-Security-Policy" content=")[^"]*(")',
                     lambda mm: mm.group(1) + STANDALONE_CSP + mm.group(2), out)
    if n != 1:
        fail("Content-Security-Policy <meta> not found in src/index.html.")
    for name, pattern in CDN_TAGS:
        body = libs[name].decode() if name != "inter.css" else inter_css
        tag = (f"<style>{body}</style>" if name.endswith(".css")
               else f"<script>{escape_script_close(body)}</script>")
        out, n = re.subn(pattern, lambda mm, t=tag: t, out)
        if n != 1:
            fail(f"inlining {name}: expected one tag, found {n}.")
    out = replace_once(out, '<link rel="stylesheet" href="style.css">', f"<style>\n{css}\n</style>", "style.css")
    out = replace_once(out, '<script src="worker.js"></script>', f"<script>\n{escape_script_close(worker_js)}\n</script>", "worker.js")
    out = replace_once(out, '<script src="script.js"></script>', f"<script>\n{escape_script_close(script_js)}\n</script>", "script.js")
    favicon = base64.b64encode((SRC / "favicon.svg").read_bytes()).decode()
    out = replace_once(out, '<link rel="icon" href="favicon.svg">',
                       f'<link rel="icon" href="data:image/svg+xml;base64,{favicon}">', "favicon")
    if re.search(r'(?:src|href)="https?://', out):
        fail("The output still references a remote URL.")
    out_wllama = strip_wllama(out, keep=True)
    out = strip_wllama(out, keep=False)
    wl = None
    version = re.search(r'const APP_VERSION = "([^"]+)";', script_js).group(1)
    shared = asset_tag("sdk", sdk.encode()) + asset_tag("kernel", unk["dist/unkernel.wasm"]) + asset_tag("distro", unk["alpine.erofs"])

    for file_name, (limit_mb, set_name, with_wllama) in BUILDS.items():
        if ONLY and ONLY != ("wllama" if with_wllama else set_name):
            continue
        base = out
        if with_wllama:
            if wl is None:
                print("📥 wllama (the in-tab model)")
                wl = wllama_files(script_js)
            engine = (f'<script>window.__WLLAMA_INLINE__ = {{ js: "{base64.b64encode(gzip.compress(wl["esm/index.js"], 9, mtime=0)).decode()}", '
                      f'wasm: "{base64.b64encode(gzip.compress(wl["esm/wasm/wllama.wasm"], 9, mtime=0)).decode()}" }};</script>')
            base = replace_once(out_wllama, "<!-- @wllama:inline-engine -->", engine, "@wllama:inline-engine placeholder")
        print(f"🐧 {file_name} ({set_name})")
        layer, meta = build_layer(set_name, lock)
        info = {"build": set_name, "file": file_name, "unkernel": UNKERNEL, "alpine": BRANCH[1:], "python": meta["python"],
                "imports": meta["imports"], "distributions": meta["distributions"], "tools": meta["tools"],
                "packages": len(meta["packages"]), "layerBytes": len(layer)}
        inline = (f"<script>window.__HERMIT_LINUX__ = {json.dumps(info)};</script>\n"
                  + shared + asset_tag("layer", layer))
        page = replace_once(base, "<!-- @linux:inline -->", inline, "@linux:inline placeholder")
        target = DIST / file_name
        target.write_text(with_notices(page, third_party_notices(file_name, version, set_name, lock, unk, wl if with_wllama else None)), encoding="utf-8")
        size = target.stat().st_size / 1e6
        if limit_mb and size >= limit_mb:
            fail(f"{file_name} is {size:.1f} MB, over its {limit_mb} MB limit (BUILDS).")
        print(f"  ✅ {target}: {size:.2f} MB (layer {len(layer) / 2**20:.1f} MiB)")


if __name__ == "__main__":
    main()
