#!/usr/bin/env python3
"""Build the Python layer for the unkernel spike.

Resolves Alpine packages (aarch64, the branch of unkernel's alpine.erofs)
with their dependencies from APKINDEX, downloads them into cache/apk/,
extracts them into one tree under fakeroot and packs that tree as an erofs
(zstd, default) or ext4 image ($SPIKE_CACHE/pylayer-<set>.ext4,
default ~/.cache/hermit-agent-v2-spike). The guest mounts it and lays it over /usr
with overlayfs (see runner.js).

    python3 build_rootfs.py                 # python3 only
    python3 build_rootfs.py --set sci       # + numpy, pandas, matplotlib

No root needed: fakeroot keeps owners at 0 inside the image.
"""
import argparse
import hashlib
import os
import shutil
import subprocess
import sys
import tarfile
import urllib.request
from pathlib import Path

sys.stdout.reconfigure(line_buffering=True)

HERE = Path(__file__).resolve().parent
# Off the Windows 9p mount: tar cannot set times or owners there.
CACHE = Path(os.environ.get("SPIKE_CACHE", Path.home() / ".cache" / "hermit-agent-v2-spike"))
BRANCH = "v3.24"          # unkernel 0.2.0-261125's image is alpine-3.24.4
ARCH = "aarch64"
MIRROR = f"https://dl-cdn.alpinelinux.org/alpine/{BRANCH}"
REPOS = ["main", "community"]

SETS = {
    "py": ["python3"],
    "sci": ["python3", "py3-numpy", "py3-pandas", "py3-matplotlib"],
    "pip": ["python3", "py3-pip"],
}

# Already in unkernel's Alpine image (or must come from it): never layered.
SKIP = {
    "musl", "busybox", "busybox-binsh", "alpine-baselayout", "alpine-baselayout-data",
    "alpine-keys", "alpine-release", "apk-tools", "libapk", "musl-utils", "scanelf",
    "ssl_client", "ca-certificates-bundle",
}


def fetch(url, dest):
    if dest.exists():
        return dest
    print(f"  get {url}")
    tmp = dest.with_suffix(dest.suffix + ".part")
    with urllib.request.urlopen(url) as r, open(tmp, "wb") as f:
        shutil.copyfileobj(r, f)
    tmp.rename(dest)
    return dest


def load_index():
    pkgs, provides = {}, {}
    for repo in REPOS:
        idx = fetch(f"{MIRROR}/{repo}/{ARCH}/APKINDEX.tar.gz", CACHE / f"APKINDEX-{repo}.tar.gz")
        with tarfile.open(idx) as t:
            text = t.extractfile("APKINDEX").read().decode()
        for block in text.strip().split("\n\n"):
            rec = {}
            for line in block.splitlines():
                if len(line) > 2 and line[1] == ":":
                    rec.setdefault(line[0], []).append(line[2:])
            name = rec["P"][0]
            info = {
                "name": name, "ver": rec["V"][0], "repo": repo,
                "deps": " ".join(rec.get("D", [])).split(),
                "csum": rec.get("C", [""])[0], "size": int(rec.get("S", ["0"])[0]),
            }
            pkgs.setdefault(name, info)
            for p in " ".join(rec.get("p", [])).split():
                provides.setdefault(p.split("=")[0], name)
    return pkgs, provides


def resolve(roots, pkgs, provides):
    out, todo = {}, list(roots)
    while todo:
        dep = todo.pop()
        if dep.startswith("!"):
            continue
        base = dep.split(">")[0].split("<")[0].split("=")[0].split("~")[0]
        name = base if base in pkgs else provides.get(base)
        if name is None:
            print(f"  warn: nothing provides {dep}")
            continue
        if name in out or name in SKIP:
            continue
        out[name] = pkgs[name]
        todo.extend(pkgs[name]["deps"])
    return out


EROFS_TOOLS = CACHE / "tools" / "root"   # erofs-utils .deb + its libs, unpacked by hand (README)


def mkfs_erofs(stage, image, compress):
    env = dict(os.environ, LD_LIBRARY_PATH=str(EROFS_TOOLS / "usr/lib/x86_64-linux-gnu"))
    # zstd as in unkernel's own alpine.erofs; 1 MiB physical clusters compress best.
    subprocess.run([str(EROFS_TOOLS / "usr/bin/mkfs.erofs"), f"-z{compress}", "-C1048576",
                    "-Efragments,dedupe,ztailpacking", "--all-root", "-L", "pylayer",
                    str(image), str(stage)], check=True, env=env, stdout=subprocess.DEVNULL)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--set", default="py", choices=sorted(SETS))
    ap.add_argument("--format", default="erofs", choices=["erofs", "ext4"])
    ap.add_argument("--pyc", action="store_true", help="add each package's -pyc subpackage (no compile at import)")
    ap.add_argument("--slack-mib", type=int, default=16)
    ap.add_argument("--compress", default="zstd,level=19", help="erofs compressor (lz4hc,level=12 decompresses faster)")
    ap.add_argument("--suffix", default="", help="added to the image name, to keep variants apart")
    args = ap.parse_args()

    (CACHE / "apk").mkdir(parents=True, exist_ok=True)
    pkgs, provides = load_index()
    chosen = resolve(SETS[args.set], pkgs, provides)
    if args.pyc:
        # foo-pyc is often a stub that depends on the real bytecode
        # (python3-pyc -> python3-pycache-pyc0), so resolve it like a root.
        extra = [n + "-pyc" for n in chosen if n + "-pyc" in pkgs]
        chosen = resolve(SETS[args.set] + extra, pkgs, provides)
    total = sum(p["size"] for p in chosen.values())
    print(f"{len(chosen)} packages, {total / 2**20:.1f} MiB of apks")

    files = []
    for p in sorted(chosen.values(), key=lambda p: p["name"]):
        fn = f"{p['name']}-{p['ver']}.apk"
        files.append(fetch(f"{MIRROR}/{p['repo']}/{ARCH}/{fn}", CACHE / "apk" / fn))

    tag = args.set + ("-pyc" if args.pyc else "") + args.suffix
    stage = CACHE / f"stage-{tag}"
    image = CACHE / f"pylayer-{tag}.{args.format}"
    if stage.exists():
        shutil.rmtree(stage)
    stage.mkdir()
    # An apk is three gzip members (signature, control, data); GNU tar reads
    # them as one archive. The control files (.PKGINFO, .pre-install, ...)
    # are dropped, so no package script runs.
    script = ["set -e"]
    for f in files:
        script.append(f"tar -xzf '{f}' -C '{stage}' 2>/dev/null")
    script.append(f"rm -f '{stage}'/.PKGINFO '{stage}'/.SIGN.* '{stage}'/.pre-* '{stage}'/.post-* '{stage}'/.trigger")
    if args.format == "ext4":
        script.append(f"SIZE=$(( $(du -sm '{stage}' | cut -f1) * 13 / 10 + {args.slack_mib} ))")
        script.append(f"rm -f '{image}'")
        script.append(f"mke2fs -q -t ext4 -L pylayer -O ^has_journal -E root_owner=0:0 -d '{stage}' '{image}' ${{SIZE}}M")
    subprocess.run(["fakeroot", "sh", "-c", "\n".join(script)], check=True)
    if args.format == "erofs":
        image.unlink(missing_ok=True)
        mkfs_erofs(stage, image, args.compress)

    print(f"stage top level: {sorted(os.listdir(stage))}")
    data = image.read_bytes()
    import gzip
    gz = len(gzip.compress(data, 6))
    print(f"image {image.name}: {len(data) / 2**20:.1f} MiB raw, {gz / 2**20:.1f} MiB gzip, "
          f"sha256 {hashlib.sha256(data).hexdigest()[:16]}")
    (CACHE / f"pylayer-{tag}.packages.txt").write_text(
        "\n".join(f"{p['name']} {p['ver']} {p['repo']}" for p in sorted(chosen.values(), key=lambda p: p["name"])) + "\n")


if __name__ == "__main__":
    main()
