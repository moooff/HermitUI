# hermit-agent-v2: can it run on tabc / unkernel?

Feasibility test from 2026-11-27. The question: can a second agent tool, hermit-agent-v2, be built on [fzakaria/tabc](https://github.com/fzakaria/tabc) instead of Pyodide? The spike code is in [hermit-agent-v2/spike/](../hermit-agent-v2/spike/README.md); nothing in `hermit-agent/` or the root app was touched.

## Outcome (2026-11-28)

The owner said go ("make hermit-agent-v2 with the WebAssembly Unix kernel"). The prototype is in [hermit-agent-v2/](../hermit-agent-v2/README.md), v0.1.0: v1's agent with its worker replaced by a Linux one, a `run_shell` tool, one 48.6 MB file (`dist/hermit-agent-v2.html`) and a scientific build as a release download. The decisions below were taken as guessed, except 4 (the committed build has pip and shell tools but no scientific stack, under 50 MB; the scientific build is separate) and 8 (Alpine's numpy and pandas, in the scientific build only). Design: [hermit-agent-v2/DESIGN.md](../hermit-agent-v2/DESIGN.md); what is still open is in its §10.

## Short answer

Yes, but not on tabc itself (the user agreed mid-run: "use unkernel"). tabc is an OCI runtime for the host: a Go supervisor starts headless Chromium and serves the page, the image's files and the network over loopback. None of that fits in one HTML file. What does fit is the engine under it, [unkernel](https://github.com/pithings/unkernel) (Linux 7.3 compiled to WebAssembly, running unmodified aarch64 Alpine programs), driven the way tabc's `page/guest.js` drives it. The spike does exactly that, and a single HTML file opened from `file://` boots Linux and runs CPython 3.14 in Chromium, with no server and no network.

What v2 would gain over v1: a real Linux (processes, `subprocess`, threads, shell tools, sqlite, OpenSSL), a guest that cannot reach the page's JavaScript at all, an interrupt that keeps the interpreter's state, and `pip install` of real PyPI wheels (pure Python and `musllinux_1_2_aarch64`) through the page's `fetch()`, with only PyPI reachable.

What it costs: pure-Python CPU work is about 12 times slower than Pyodide in Chromium, numeric work much more, the first import of pandas or matplotlib takes seconds instead of about one, Firefox (151, with JSPI forced on) is another 8 times slower, and an offline build with numpy, pandas and matplotlib does not fit the 50 MB budget as it stands.

## tabc and unkernel

| | tabc | unkernel |
|---|---|---|
| What it is | OCI runtime (`runc` replacement), Go | Linux kernel as one wasm module plus a TypeScript SDK (npm `unkernel`) |
| Where it runs | Host: supervisor process, headless Chromium, Docker/Podman integration | Any page or worker with JSPI; Node 24 |
| Files | Supervisor serves image layers over HTTP | Disks as `BlockDevice` objects (bytes in memory work), 9p mounts of a JS file system (`MemoryFs`) |
| Network | Supervisor dials from the container's netns over WebSocket | Off unless given a backend: Wisp proxy, own backend, or `fetchRoutes` (plain HTTP answered by `fetch()`) |
| License | MIT | SDK MIT; kernel and base system GPL-2.0-only |
| Age | 1.0.0, November 2026 | 0.2.0 prereleases, a new build almost daily |

The version the spike pins is the one tabc pins, `unkernel@0.2.0-261125-cec0a49`, with its release's `alpine.erofs` (Alpine 3.24.4).

## What the spike built

- `build_rootfs.py` resolves Alpine 3.24 aarch64 packages and their dependencies from APKINDEX, unpacks them under fakeroot and packs one read-only layer (erofs with zstd or lz4, or ext4). Python 3.14.10 alone: 11 MB; with `.pyc`: 14.5 MB; with numpy, pandas, matplotlib and all `.pyc`: 50 MB.
- `guest-worker.js` boots the kernel inline in a worker (the tabc pattern), from three images passed as bytes: kernel, Alpine, our layer. A setup step mounts the layer and lays it over `/usr` with overlayfs (writable tmpfs on top). A `MemoryFs` at `/work` is the workspace: the page reads and writes it and gets every guest change as an event. No network device unless asked.
- `assemble.py` writes a served site and one self-contained HTML file (assets gzip+base64, inflated with `DecompressionStream`).
- `e2e_spike.py`, `e2e_pip.py` and `pyodide_baseline.py` drive it with Playwright; results are JSON files in `~/.cache/hermit-agent-v2-spike/`.

Two things had to be solved for the single file, both in the build:

1. Chromium on a `file://` page starts no module worker from a blob URL, and a classic worker there can neither `import()` nor `importScripts()` another blob. The worker's whole code has to be one classic script. `assemble.py` therefore turns the SDK's two ES modules into IIFEs (export list to return value, import list to destructuring) and prepends them to the worker. v1 hit the same wall (`new Worker(url)`, "classic on purpose").
2. The SDK resolves `new URL("./unkernel.wasm", import.meta.url)` at load time, which throws on a blob base. The conversion substitutes a dummy base; every file comes as bytes anyway.

## Results

Chromium 149 (Playwright's headless shell) unless noted; one CPU; times in ms. "Exec" runs a fresh `python3` per call; "interpreter" is one long-lived Python process fed one JSON line per step, like v1's Pyodide.

| Check | unkernel, http | unkernel, file:// | Pyodide 0.29.5 (v1) |
|---|---|---|---|
| Page to ready | 340 to 450 | 1,435 (1,200 of it inflating 28 MB) | 1,150 + 743 for numpy/pandas/matplotlib |
| Fresh `python3`, print version | 1,715 (438 with stdlib `.pyc`) | 1,765 | 14 |
| Fresh `python3`, print | 361 (207 with stdlib `.pyc`) | 372 | 1 |
| Interpreter start | 3,600 (660 with stdlib `.pyc`) | 3,600 | (in boot) |
| Interpreter step (`print(x+1)`) | 2 | 2 | 1 |
| `sum(i*i for i in range(2_000_000))` | 2.1 s | 2.2 s | 0.17 s |
| Import sqlite3, ssl, json, csv, ... (first, in the interpreter) | 1,900 (330 with stdlib `.pyc`) | 1,960 | 26 |
| `subprocess.run(['sh', ...])` | works | works | `OSError`, no processes |
| `threading` | works | works | `RuntimeError` |
| Network without a backend | DNS fails, `ENETUNREACH` | same | blocked by the page (DESIGN §10) |
| Workspace round trip and change events | create, write, mkdir, remove reported | same | (v1's own snapshot diff) |
| Infinite loop, 3 s timeout | SIGKILL at 3.0 s, next run 0.37 s | same | worker terminated |
| Interpreter: SIGINT on timeout | `KeyboardInterrupt`, globals kept | same | not without SharedArrayBuffer |
| Interpreter: code ignores SIGINT | SIGKILL 2 s later, fresh interpreter | same | worker terminated |

With COOP/COEP (cross-origin isolated) the numbers were the same: the shipped kernel is the one-CPU build, and the SMP kernel was not tried (see decisions).

Scientific stack, first import in a running interpreter (Alpine's py3-numpy 2.4.6, py3-pandas 3.0.3, py3-matplotlib 3.10.6):

| Layer | numpy | pandas | matplotlib (Agg, savefig) | 300x300 matmul after import |
|---|---|---|---|---|
| zstd erofs, no `.pyc` | 8.2 s | 25.0 s | 23.7 s | 470 ms |
| zstd erofs, package `.pyc` only | 5.4 s | 7.3 s | 9.1 s | 470 ms |
| zstd erofs, all `.pyc` (stdlib too) | 4.1 s | 4.1 s | 6.6 s | 470 ms |
| same, uncompressed ext4 | 4.1 s | 3.5 s | 6.6 s | 470 ms |
| Pyodide 0.29.5 | about 0.5 s | 1.2 s | 0.9 s | not measured |

Without stdlib `.pyc` the main table's first rows are much slower: Alpine ships the bytecode in separate `-pyc` packages (`python3-pyc` is a stub that pulls in `python3-pycache-pyc0`), and the guest's user cannot write `__pycache__` under `/usr`, so every start compiled the stdlib again. Compression costs nothing measurable: the zstd erofs image loads as fast as an uncompressed ext4 of 282 MB. lz4hc erofs did not mount (the kernel apparently lacks erofs lz4 support), so zstd it is. numpy 2.5.5 installed from PyPI with pip (below) imported in 1.1 s against 4.1 s for Alpine's 2.4.6 with OpenBLAS; why was not traced.

Floating point and SIMD run on kwemu's interpreter even inside JIT-compiled blocks (unkernel's known limits), so numpy-heavy work stays slow.

Firefox 151 (Playwright's build) has no JSPI by default and refuses to boot ("WebAssembly.Suspending and WebAssembly.promising not defined"). With `javascript.options.wasm_js_promise_integration` on, every check passes, from http and from `file://`, but about 8 times slower than Chromium: the CPU loop takes 17 s, a fresh `python3` 1.4 s, the stdlib imports 38 s. The guest JIT does run there (2,500 blocks compiled). unkernel lists Firefox 153+ as supported; whether 153 is faster was not testable here.

### pip from PyPI

With a layer that has pip (17 MB) and the network set to `fetchRoutes` with two names, `http://pypi` (answered by `fetch("https://pypi.org/...")`, file links rewritten) and `http://files` (`https://files.pythonhosted.org`), from a `file://` page (Origin `null`):

| Step | Result |
|---|---|
| `pip install six humanize` | 5.9 s, works |
| `pip install --only-binary=:all: msgpack` | 6.8 s, `msgpack-1.2.4-cp314-cp314-musllinux_1_2_aarch64.whl`, imports and runs |
| `pip install --only-binary=:all: numpy` | 42 s (numpy 2.5.5 wheel), then `import numpy` in 1.1 s |
| `urllib` to example.com, or HTTPS to pypi.org | "Name does not resolve" |
| What the page fetched | only `pypi.org/simple/<name>/` and the wheels on files.pythonhosted.org |

PyPI and files.pythonhosted.org send `Access-Control-Allow-Origin: *`; Alpine's CDN does not, so `apk add` would need a proxy. One fix was needed: `fetch()` undoes the CDN's gzip, so relaying the upstream `Content-Length` truncated text files (pip's PEP 658 `.metadata`) and broke their hashes. The relay now rebuilds each answer with its type and bytes only.

### Single-file sizes

The kernel (4.4 MB gzip), Alpine (3.9 MB) and the SDK take about 12 MB of the file after base64; the rest is the Python layer, which is zstd inside already, so base64 adds a third. `import_set.py` ran a pandas and matplotlib workload (read_csv, groupby, pivot_table, date_range, a bar chart) and recorded what it loaded: 753 module files and 121 shared libraries.

| Build | Layer (erofs) | One HTML file |
|---|---|---|
| Python only, no `.pyc` | 11.2 MiB | 29.7 MB |
| Python, `.pyc` | 14.5 MiB | 31.7 MB |
| Python, pip, `.pyc` | 17.3 MiB | 35.4 MB |
| numpy, pandas, matplotlib, no `.pyc` | 34.0 MiB | 58.6 MB |
| same, all `.pyc` | 50.1 MiB | 80.5 MB |
| A: `.pyc` only for the 753 loaded modules | 40.2 MiB | 67.0 MB |
| B: no matplotlib, fontTools, Pillow and friends | 38.8 MiB | (not built) |
| A and B: numpy and pandas only | 31.2 MiB | 54.6 MB |

Even numpy plus pandas alone misses the 50 MB budget v1's offline build keeps. Going further means sourceless bytecode (drop the `.py` of modules that have a `.pyc`; library tracebacks lose their source lines) or dropping OpenBLAS-heavy parts, neither tried.

## What this means for a v2

Things that get better than v1:

- Isolation. v1's agent code reaches the worker's JS globals through Pyodide's `js` module and can forge messages (AGENTS.md, DESIGN §4.1); the main thread has to treat the worker as hostile. In unkernel the agent's code is an aarch64 process under a Linux kernel inside a wasm instance; it has no path to JavaScript other than the devices the page gives it (console, vsock, 9p, the network backend). The page still validates what it gets, but the attack surface shrinks to those channels.
- Network policy as configuration. No backend means no network interface at all. With `fetchRoutes` the allowlist is the list of names, enforced outside the guest. v1 has to prove its block in the browser (PHASE0_FINDINGS); here the proof is that the guest has nothing to send through.
- Real Linux. Processes, shells, `git`, compilers if installed, threads, sqlite, OpenSSL. Tasks v1 had to refuse (run a test suite with `subprocess`, a CLI tool, a shell script) become possible.
- Interrupt and timeouts. SIGINT gives Python a `KeyboardInterrupt` and keeps the session's variables; SIGKILL is the fallback. v1 terminates the worker and restarts Pyodide.
- Effect tracking. `MemoryFs.onChange` reports every guest change to `/work` as it happens; v1 diffs snapshots.
- Packages. Any musllinux aarch64 or pure-Python wheel from PyPI, instead of Pyodide's package list.

Things that get worse:

- Speed. About 12x slower on pure Python, more on numerics, and seconds per heavy import. The agent's typical step (a few lines of pandas over a small CSV) would go from tens of milliseconds to seconds once the libraries are loaded, and the first import costs 5 to 9 s each.
- Size. The offline build with numpy, pandas and matplotlib is 80.5 MB as one file (zstd erofs, all `.pyc`); v1's is 38 MB. The plain Python build is 31.7 MB (with `.pyc`), with pip 35.4 MB, where v1's standalone is small and loads Pyodide from jsDelivr. See the size table below.
- Browsers. Chromium-based browsers only, today. Firefox needs 153+ (or a pref) and was 8x slower in the build available; Safari 27+ is listed upstream but not tested.
- Maturity. unkernel is weeks old, releases almost daily, and its kernel wall is new, unaudited code (tabc's design doc says so). Pinning a version and its hashes, as the spike does, is a must.
- Licensing. The kernel and base are GPL-2.0-only. Shipping them inside the HTML is distribution: the file needs the license texts and a way to the corresponding source (unkernel's repository at the pinned commit), as v1 already does for its inlined libraries (DESIGN §8).

Not yet known: memory use on phones (the guest got 1024 MiB), behaviour over long sessions (hundreds of steps), the SMP kernel, snapshots (the SDK can snapshot and restore a whole machine, which could become session export), Safari, Firefox 153.

## Suggested shape, if you go ahead

- A sibling app `hermit-agent-v2/` with its own `src/`, `build.py`, `tests/` and an AGENTS.md that extends the root one, like v1. The agent loop, UI, supervision model, session export and most of v1's pure logic can be copied (with DESIGN §9-style source rows); the worker and the interpreter client are new.
- Worker: one classic script built from the SDK (the spike's conversion) plus our code; boot from inlined images; `/work` as `MemoryFs`; one long-lived Python driver; SIGINT then SIGKILL on timeout.
- Builds: a small one (kernel, Alpine, Python with `.pyc`, pip: 35 MB) that installs heavy libraries from PyPI on demand, and possibly a larger offline one.
- Layers: zstd erofs with every package's `-pyc` (stdlib included); without it each start recompiles the stdlib.
- Tests: the spike's Playwright checks become the e2e base; v1's real-model suites can run unchanged against the new interpreter once the tool protocol is the same.

## Decisions for you

Each item has the guess the spike went with.

1. Go or no go. v2 trades speed (12x and more) and browser reach (Chromium only for now) for a real Linux, stronger isolation and PyPI packages. Guess: worth a v2 prototype as a separate tool next to v1, not a replacement.
2. Base on unkernel directly, or wait for tabc to offer a browser-only mode? Guess: unkernel directly; tabc contributes a pattern, not code we can ship.
3. Which unkernel version, and how often to bump. Guess: pin one build with hashes (as tabc does) and bump on purpose, rerunning the spike checks.
4. Offline build contents and size budget. 80.5 MB with numpy, pandas and matplotlib, 54.6 MB trimmed to numpy and pandas (sizes table). Options: raise the budget for v2; sourceless bytecode; no scientific stack offline and pip instead. Guess: a small build with pip (35 MB) as the main file, and an offline scientific build only if you accept about 80 MB.
5. Network for pip. Allow PyPI through `fetchRoutes` by default, behind a per-step approval like v1's network setting, or never? Guess: off by default, a setting that allows only pypi.org and files.pythonhosted.org, each install shown as a step that asks.
6. Distribution. Inline everything (one file of 30 to 80 MB) or a small HTML that downloads pinned images from a CDN? GitHub release assets send no CORS headers; jsDelivr serves npm packages, so our layer would have to be published as an npm package. Guess: inline, like v1's offline builds.
7. Firefox. Require Chromium for now, or wait for Firefox 153 and measure? Guess: show a notice outside Chromium, retest when 153 is in Playwright.
8. Alpine packages or PyPI wheels for numpy and pandas. Alpine's are built into the layer and work offline; PyPI's (numpy 2.5.5) are newer and imported in 1.1 s against 4.1 s, but cost a 42 s install per session (nothing persists). Guess: Alpine's in an offline build, PyPI's otherwise; trace the import gap first.
9. Run as root or as `user`. The spike runs programs as uid 1000 and does setup as root. Guess: keep `user`; nothing the agent needs requires root.
10. Memory. 1024 MiB for the guest. Guess: 1024 on desktop, `autoMemoryMiB()` on phones, untested.
11. Session export. v1 exports workspace files and history. v2 could add a machine snapshot (memory plus disks) to resume a running interpreter. Guess: files only, as v1; snapshots later if needed.
12. License notices. The spike puts a one-line comment in the HTML. A real build needs GPL-2.0 and MIT texts and a source pointer in the file. Guess: reuse v1's `licenses/` mechanism.

## Reproduce

See [hermit-agent-v2/spike/README.md](../hermit-agent-v2/spike/README.md). Large files (images, single-file builds, results) are in `~/.cache/hermit-agent-v2-spike/`, outside the repo.
