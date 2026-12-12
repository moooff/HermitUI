# HermitUI Agent v2: design

v2 is HermitUI Agent (`../hermit-agent/`) with Linux instead of Pyodide. The agent loop, supervision, gating, checkpoints, sessions and the UI are v1's, copied (§9); v1's DESIGN.md describes them and still holds. This file covers what is different. The feasibility spike and its measurements: [`../reports/hermit-agent-v2-unkernel.md`](../reports/hermit-agent-v2-unkernel.md).

## 1. What v2 is

The agent's code runs on a Linux kernel compiled to WebAssembly ([unkernel](https://github.com/pithings/unkernel), Linux 7.3), with unmodified Alpine Linux 3.24 programs for aarch64, all inside a worker of the page. Compared with v1:

| | v1 (Pyodide) | v2 (unkernel) |
|---|---|---|
| Python | CPython 3.13, WebAssembly build | CPython 3.14, Alpine's aarch64 build, emulated |
| Shell, programs | none | bash, busybox, git, sqlite3, jq, make, tcc (C), lua |
| Subprocesses, threads | fail | work |
| Packages | Pyodide's list, loaded per step from the CDN or the file | in the layer; pip from PyPI in a step the user allows |
| Agent code reaches JavaScript | yes, through `js` (the worker is hostile) | no: it is a process in a guest kernel |
| Network policy | patched browser APIs plus CSP | no network device; two routes answered outside the guest |
| Timeout | the worker is killed, variables lost | SIGINT: KeyboardInterrupt, variables kept |
| Speed | near native for Python | plain Python ~10x slower, big imports take seconds |
| Browsers | Chromium, Firefox | Chromium (JSPI); Firefox behind a pref |
| One file | 0.4 MB (+38 MB offline) | 50.1 MB (core, terminal included), 96.6 MB with the scientific stack |
| A shell for the user | none | a terminal into the same system (EXTRAS.md) |

## 2. The single file

`build.py` puts everything into one HTML file that works from `file://` with no server:

- The page: v1's `index.html`, `style.css`, `script.js`, libraries and font, inlined as v1 does.
- Four non-script blocks, `<script type="application/x-hermit-asset" id="linux-…">`, gzip + base64: `sdk` (unkernel's SDK as one classic script), `kernel` (`unkernel.wasm`, 11 MB raw), `distro` (unkernel's `alpine.erofs`, the base system with busybox) and `layer` (ours, §6). They are not JavaScript, so the browser doesn't parse them; `loadLinuxImages` reads their text once per page.
- `window.__HERMIT_LINUX__`: the layer's manifest (import names, programs, distributions and versions) for the system prompt and the Linux panel.

Two things had to be solved for `file://` (from the spike): Chromium starts no module worker from a blob URL there, and a classic worker can neither `import()` nor `importScripts()` another blob. So the SDK's two ES modules are rewritten into one classic script (`classic_sdk`: export list to a return value, import list to a destructuring, `import.meta.url` to a stand-in base) and the worker's code is that script followed by `hermitWorkerMain`. The SDK's one dynamic `import()` is on its GL path, which this app doesn't use.

## 3. The worker and the guest

`hermitWorkerMain` (src/worker.js) keeps v1's protocol: `{ id, op, … }` in, `{ id, ok, result }` out, `{ id, live }` for output while a step runs (and for boot stages).

**Boot** (`boot`): the worker inflates the three images itself (`DecompressionStream`), so the main thread stays free, then `createKernel` with the kernel, the base as the root disk, our layer as a second read-only disk, 1024 MiB of memory, two MemoryFs mounts and the PyPI routes (§5). A setup script, run once as root, mounts the layer (erofs) and lays each of its top folders (`usr`, `etc`, `bin`) over the base's with overlayfs, with a tmpfs on top. Then the driver starts. Measured from `file://` in Chromium (tests/e2e_v2.py): page to idle 1.9 s; of the boot's 1.4 to 1.6 s, 0.14 to 0.24 s inflating, 0.3 s kernel and setup, 1.0 s starting Python (unkernel 0.3.0-261211, Linux 7.3.8, 2026-12-12). The kernel's console is kept (400 lines) for the Linux panel.

**Mounts:** `/workspace` is a MemoryFs, a file tree in the worker's memory that the guest mounts over 9p; files the page writes belong to uid 1000, the guest's `user`, so the agent can change them. `/opt/hermit` is a read-only MemoryFs with the driver and the matplotlib backend: the agent can't change the harness.

**The driver** (`DRIVER_PY`): one long-lived `python3` process, run as `user` in `/workspace`, reading one JSON request per line on stdin. Its protocol goes out on a private copy of stdout; fds 1 and 2 become one pipe, which a thread forwards as `{"live": text}`, so a print, a traceback and a subprocess's output arrive in the order written. At the end of a step a random marker goes down that pipe; when the thread has read it, all output has been forwarded and the answer `{"done": …}` follows. fd 0 becomes `/dev/null`: `input()` and child processes read end-of-file, not requests. A Python step runs `exec` in one namespace (variables persist, as in v1); a shell step (`lang: "sh"`) runs `bash -c` as a child. Both get v1's figure capture and workspace-module reload; packages pip installed into `~/.local` are added to `sys.path` as they appear.

**The terminal** (EXTRAS.md §1): bash on a pty (`termOpen`), its bytes to xterm.js in the page. Guest changes to `/workspace` while no step runs are reported (`{ term: "changed" }`) and pulled by the page as the user's (`pull`, `pullGuestChanges`): when Linux is idle, before any re-seed and before every step. A step's diff therefore never contains them.

**Seeding** writes and removes only the files that differ from what the page holds, so folders and unchanged files keep their identity (a shell keeps its working directory); empty folders and links a step left stay. An upload or delete reaches Linux at once when it is idle (`syncSoon`).

**What a step changed** is read outside the guest: after the answer, `listing` walks the MemoryFs and hashes every regular file (cached per inode and version, so unchanged files aren't hashed again), and the worker returns the changed files' bytes. Agent code could find the driver's private fds under `/proc/self/fd` and write a fake answer; that ends its own step early with output it chose, which a print can do too. It can't fake the files.

**Timeouts:** the worker sends SIGINT when the step's time is up. Python raises KeyboardInterrupt inside the step; the driver reports it and lives on, with the variables. A step that ignores SIGINT gets 6 s, then the driver process is killed (SIGKILL) and the next step starts a fresh one, with a note saying so. A shell step runs `bash` in a process group of its own (`start_new_session`); on SIGINT the driver sends that group SIGTERM, then SIGKILL after 2 s, so pipes and background processes the step started stop with it (killing only `bash` left them running: a hung `curl` kept a port, and output piped into `tail` never arrived). Processes started by earlier steps keep running. The step reports a plain message instead of a KeyboardInterrupt traceback. Linux keeps running either way, and the files stay as the step left them; the effect gate then decides on them like on any failed step. The main thread's own time limit (the step's plus 30 s) only catches a worker that hangs, and then reboots Linux from the canonical workspace (v1's rollback). Kill and Stop also reboot (about 1.5 s).

## 4. The agent's tools

v1's tools plus `run_shell` (`{ command }`), which runs alone like `run_python`. In the text protocol a ```` ```bash ```` (or `sh`, `shell`) fence is a shell step. A step keeps its language in `step.lang` ("sh" or empty); the card highlights it as bash, the transcript writes a bash fence, and sessions carry it (`lang` in the step's strings; older exports have none). The system prompt describes Linux, the programs the layer has (`NAMED_TOOLS`), what the installed libraries are for (`LIBRARY_USES`, only those present), that the processor is emulated, and the interrupt on timeout. v1's 32-bit warning, "no subprocesses" and runpy advice are gone; a guessed `<bash>` tag or an unknown `bash` tool now points to the shell.

## 5. Network and isolation

- **No network device** but the one the SDK's `fetchRoutes` gives: the guest resolves exactly two names, `pypi` and `files`, and plain HTTP to them is answered by the worker's `fetch()` from `https://pypi.org` and `https://files.pythonhosted.org`. Every other name fails to resolve (`example.com` in the e2e test). `/etc/pip.conf` points pip there; the index's file links are rewritten to `http://files/`, so pip needs neither TLS nor a third host.
- **Closed unless allowed:** the routes answer 403 and record the attempt unless the running step was allowed the network. With Settings → Allow network re-runs on, such a step is held and offers "Allow network & re-run" (v1's flow); the re-run reboots Linux and runs the step with the routes open. Off (the default), attempts are only noted. What such a re-run can send: requests to those two hosts, whose paths could carry data from the files; the banner says so.
- **The page's own policy:** v1's CSP and connection lock, unchanged, except that the worker isn't restarted when the lock is set. v1 restarts it because agent code reaches the worker's `fetch` and, in Firefox, a worker keeps the policy it started with. Here agent code can't reach any JavaScript, and the worker's fetch only relays for an allowed step, which needs re-runs on, which means no lock.
- **The guest as a boundary:** agent code is an aarch64 process under a Linux kernel in a wasm instance; the kernel and its host-side devices (unkernel's "kernel wall") are new, unaudited code. Claims in the UI stay at what the e2e tests show: no host but PyPI's resolves, and PyPI only for an allowed step.

## 6. The layer and the builds

`layer.lock.json` pins every Alpine package (name, version, sha256 of the apk) for every set; `build.py --update-lock` re-resolves them from APKINDEX (Alpine drops old versions from its mirrors, so a lock can go stale; the build then fails loudly). The build unpacks the apks (no install scripts run), adds pinned PyPI wheels Alpine lacks (`WHEELS`: et_xmlfile, which openpyxl needs to write, python-docx, python-pptx, markdownify) compiled to hash-checked bytecode, drops what nothing here can use (`PRUNE`: the static libc, git's network helpers, ensurepip's wheels, tkinter), writes `/etc/pip.conf` and packs one erofs image, zstd level 19, fixed time and UUID. Every package's `-pyc` subpackage goes in (Alpine's bytecode is hash-checked, so the image's file times don't matter; without it every start compiles the stdlib, since the guest's user can't write under `/usr`), except pip's (`NO_PYC`).

`DEPS_DROP` corrects Alpine's dependency lists where they cost size for nothing: py3-openpyxl declares pandas and numpy (optional extras), git libcurl (only its http helpers), mpdecimal libstdc++ (only for libmpdec++), qrcode setuptools.

| Build | Contents | Layer | File |
|---|---|---|---|
| `hermit-agent-v2.html` (committed, < 70 MB; 50.1 MB with the terminal library) | Python 3.14, pip, bash, git, sqlite3, jq, make, tcc + musl headers, lua, openpyxl, xlsxwriter, python-docx, python-pptx, lxml, Pillow, markdown, markdownify, bs4, jinja2, pyyaml, qrcode, tabulate, xmltodict | 25.4 MiB | 50.1 MB |
| `hermit-agent-v2-sci.html` (release download) | the same plus numpy, pandas, matplotlib, seaborn (without scipy and statsmodels) | 59.1 MiB | 96.6 MB |
| `hermit-agent-v2-wllama.html` (committed, no size limit) | the core build plus the in-tab model engine (§11) | 25.4 MiB | 53.4 MB |

The kernel (4.4 MB gzip) and the base (3.9 MB) are the same in both. GNU coreutils, grep, sed, gawk, findutils and diffutils were left out for the budget: busybox has them all. The sci build opens in about 2.4 s; a first step that imports pandas and matplotlib and draws a chart takes about 15 s, later ones far less.

## 7. Tests

- `node tests/run.mjs`: v1's unit tests, adapted (Pyodide's package tests are gone; the prompt, `run_shell`, bash fences and the new hints are tested).
- `tests/e2e_v2.py`: the built file from `file://` in Chromium against v1's mock endpoint: boot and the Linux panel, a native task (shell, tcc in both modes, subprocess and threads, sqlite3/jq/lua, an exit status), a ```` ```bash ```` fence, both timeout paths and a shell step stopped with its processes, a held and rejected `rm` of the user's file, the network (nothing resolves; PyPI held; with `--pypi` a real install), export → import with shell steps. It writes timings to `tests/results/`.

## 8. Licenses

The kernel and the base system are GPL-2.0, the SDK MIT, Alpine's packages each under their own license. Shipping them inside the HTML is distribution, so every built file carries a notices block (`#thirdPartyLicenses`): the page's libraries (licenses/), unkernel's LICENSE, LICENSE-MIT and THIRD-PARTY.md, every Alpine package of the layer with its license and source location (aports at the branch, Alpine's distfiles mirror), and the PyPI wheels' own license files. unkernel's source pointer is its repository at the pinned commit.

## 9. Code copied from v1

Copied from `hermit-agent/` at 9ab577e (v0.3.38) plus its then-uncommitted `joinFinalAnswer` (the finish text shown once): `src/index.html`, `src/style.css`, `src/script.js`, `src/favicon.svg`, `tests/*.test.mjs`, `tests/extract.mjs`, `tests/run.mjs`, `tests/check.mjs`, `tests/mock_openai.py`, and the library part of `build.py`. Changed in the copy: what §2 to §5 describe, Pyodide's package code and `BUNDLED_LIBRARIES` (removed), `moduleNotFoundHint` and `networkFailureHint` (rewritten), `applyConnectionLock` (no restart). Not copied: `src/worker.js` (new), v1's e2e suites (Pyodide-specific; `e2e_v2.py` replaces them for now). A fix to the shared agent logic (sections 2 to 4, 6 to 9 of script.js) should be ported to v1 and the other way round.

## 10. Decisions and open items

Taken for the prototype, from the spike report's list (the guesses, unless noted): built as a separate app next to v1, on unkernel directly, version pinned; one committed file under 50 MB with pip (raised to 70 MB by the owner on 2026-12-02) and a release download with the scientific stack; network off by default, PyPI only and per step when re-runs are on; Chromium only, with a clear message elsewhere; Alpine's numpy and pandas in the scientific build; programs run as `user`; 1024 MiB of guest memory; session export holds files and history only (no machine snapshots); notices as §8.

Open: Firefox once a release has JSPI on by default (retest speed); memory and speed on phones; long sessions (hundreds of steps); the SMP kernel; machine snapshots as a way to resume a session with its variables; v1's real-model suites against v2; a project page.

## 11. The model in this tab (wllama build)

`dist/hermit-agent-v2-wllama.html` (committed, 53.4 MB; no size limit for this build, the owner's call) is the core build plus [wllama](https://github.com/ngxson/wllama) 3.6.1, llama.cpp compiled to WebAssembly, so a GGUF runs in the same tab as Linux and no request leaves it. It is made from the same `src/`: the code sits between `@wllama:start`/`@wllama:end` markers (HTML, CSS and JS comment forms, as in the root app), which `build.py` strips from the other builds, so the core file carries none of it (still 49.15 MB).

- **Engine:** `build.py` takes `esm/index.js` and `esm/wasm/wllama.wasm` from the npm tarball of the version `WLLAMA_CDN_BASE` (src/script.js) names, checked against `WLLAMA_INTEGRITY`, and inlines them gzip + base64 as `window.__WLLAMA_INLINE__`. The page inflates them on the first load: the module as a blob URL, the wasm as a `data:` URL (wllama's worker can't load a blob URL from a `file://` page). As in the root app, `Worker` is patched during a load to start wllama's module worker as a classic one.
- **Settings:** "Model runs" picks the endpoint or this tab. In this tab: a .gguf from the file picker, or a URL (`hf:user/repo/file.gguf`, a Hugging Face `/blob/` link, a direct link) downloaded into memory (`MemBlob`, never browser storage; never wllama's `loadModelFromUrl`, which writes to OPFS), the context size (default 16384, halved on a failed allocation down to 4096, the root app's `getLoadedContextInfo().success === false` check) and WebGPU.
- **Requests:** `streamChat` hands the same payload to `streamInTab`, which calls wllama's `createChatCompletion` with the GGUF's own chat template (`jinja: true`). wllama passes the options to llama.cpp's server code and returns its OpenAI stream chunks, so tool calls, reasoning (`reasoning_content`), usage and llama.cpp's `timings` arrive as from a llama.cpp server; tool-call deltas go through the same `mergeToolCallDeltas`. `reasoning_effort` becomes `chat_template_kwargs { enable_thinking, reasoning_effort }`. Image parts become a note (text-only models). The result has `streamChat`'s shape, so the agent loop, compaction, stats and retries are unchanged.
- **Capabilities:** the loaded model stands in for the endpoint probe (`applyInTabCaps`): reasoning levels from its template (`parseReasoningTemplateSupport`), tool calls from whether the template handles `tools` (`toolSupportFromProps`), the context size from the loaded context.
- **Lock:** when the first task starts with the model in this tab, the lock is `connect-src blob: data:`: the tab can reach no host at all (tests/e2e_wllama.py fetches the internet and is refused). A later endpoint or model download then needs a reload, and Settings says so (`inTabLockHint`).
- **Memory:** the model's heap (up to 4 GiB without Memory64) comes on top of the guest's 1024 MiB and the workspace.
- **Speed:** on `file://` the page isn't cross-origin isolated, so the CPU path has one thread; served with COOP/COEP (benchmark/serve.py) it gets all cores. WebGPU is the fast path for anything beyond 1 to 2 B parameters.

Open: a run on a real WebGPU device (this machine's WSL has none: Chromium sees only SwiftShader); which small model is good enough for the agent.

