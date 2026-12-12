# HermitUI Agent v2 — agent rules

HermitUI Agent v2 (`hermit-agent-v2/`) is the supervised agent of `hermit-agent/` running its code on a real Linux kernel in the browser tab instead of Pyodide: [unkernel](https://github.com/pithings/unkernel) (Linux compiled to WebAssembly) with Alpine Linux aarch64 programs, Python 3.14, bash, tcc, git and sqlite3. It ships as one HTML file, `dist/hermit-agent-v2.html`. This file extends the root [`../AGENTS.md`](../AGENTS.md); read that first: every root rule applies here unless a line below overrides it. It also inherits v1's rules ([`../hermit-agent/AGENTS.md`](../hermit-agent/AGENTS.md)) except where they are about Pyodide. Claude Code reads this file through a local `CLAUDE.md` symlink, gitignored like the root's (never commit it).

## Hard rules
- **Root rules here:** ephemerality covers the guest: the kernel's memory, its disks and `/workspace` (a MemoryFs) live in the worker only; never use the SDK's IndexedDB stores, OPFS disks or snapshots to storage. Exporting the session to a file the user picks is the only persistence. `DOMPurify.sanitize()` covers imported session content as well as model output.
- **The guest is untrusted:** agent code runs as Linux programs in the worker's kernel and can't reach JavaScript, but whatever comes out of the guest (the driver's JSON lines, console output, file contents) is data. The worker reads the listing and changed files from the MemoryFs itself, never from the guest; the main thread validates every worker message (DESIGN.md §3).
- **Network:** the guest has no network device but the SDK's `fetchRoutes` for two names, `pypi` and `files`, answered by the worker's `fetch()` only while a step runs with network allowed (DESIGN.md §5). Never add a route, a Wisp backend or a generic proxy without the owner's say.
- **API key:** never reaches the worker or an export.
- **Import:** restores a session paused; nothing runs by itself.
- **Sandbox claims:** UI text about isolation and the network says only what was proved (DESIGN.md §5, tests/e2e_v2.py).
- **Pinned engine:** unkernel's version, its npm integrity and the Alpine image's sha256 are pinned in `build.py`; the layer's packages in `layer.lock.json`. Bump on purpose, rerun the e2e suite and compare the timings.
- **Root app and v1:** work here never edits `../src/`, `../build.py`, `../tests/`, `../dist/` or `../hermit-agent/`. A bug found in v1 on the way gets its own commit there, and you say so.
- **Copy, don't import:** code from `../hermit-agent/src/` is copied and adapted; DESIGN.md §9 names the source commit, so fixes can be ported both ways. When you fix copied code here, say whether v1 needs the fix too.

## Build & test
`python3 build.py` writes `dist/hermit-agent-v2.html` (core: must stay under 70 MB, the owner's call, 2026-12-02; 50.1 MB now; GitHub warns on a push of a file above 50 MiB, which is expected), `dist/hermit-agent-v2-sci.html` (plus numpy, pandas, matplotlib, seaborn; gitignored, a release download) and `dist/hermit-agent-v2-wllama.html` (core plus the in-tab model, DESIGN.md §11; committed, no size limit: the owner's call, 2026-11-28). It needs `tar` and `mkfs.erofs` and caches downloads and layer images in `~/.cache/hermit-agent-v2` (the 9p Windows mount can't hold an unpacked root file system). A new layer takes minutes (zstd level 19); unchanged ones come from the cache. `--only core` builds one; `--update-lock` re-resolves the Alpine packages. Details on every test: [tests/README.md](tests/README.md).
```bash
node tests/run.mjs                                            # unit tests (pure logic), seconds
../benchmark/.venv/bin/python -W ignore tests/e2e_v2.py        # built file in Chromium, mock endpoint, ~1 min
../benchmark/.venv/bin/python -W ignore tests/e2e_v2.py --pypi # plus a real pip install from PyPI
../benchmark/.venv/bin/python -W ignore tests/e2e_v2.py --app dist/hermit-agent-v2-sci.html   # the sci build
../benchmark/.venv/bin/python -W ignore tests/e2e_wllama.py --serve   # the wllama build with a real GGUF, minutes
```
- In-tab model code lives between `@wllama:start`/`@wllama:end` markers in `src/` (as in the root app) and is stripped from the other builds; what is left must stay valid, and the core build must carry none of it (e2e_wllama.py checks). wllama's version is `WLLAMA_CDN_BASE` in `src/script.js`, its npm tarball pinned in `WLLAMA_INTEGRITY` (build.py): bump both together. The root app's wllama rules apply (never `loadModelFromUrl`, keep the `getLoadedContextInfo().success === false` check); `reasoning_format` stays llama.cpp's default here, since streamChat reads `reasoning_content`.
- Unit tests slice functions out of `src/script.js` by name (`tests/extract.mjs`, as in v1). Renaming a listed function fails the suite; the brace pitfall applies (write `\x7b`/`\x7d` in strings, regexes and comments of sliced functions).
- Layer changes (`CORE`, `SETS`, `DEPS_DROP`, `PRUNE`, `WHEELS` in build.py) change the image's cache key. Check the size line of the build, and that the guest still boots and runs the native scenario.
- Chromium only, for now: Firefox 151 needs a pref for JSPI and is ~8x slower (spike report). Don't add Firefox to the e2e suite until a release has JSPI on by default.
- Real-model runs: v1's `e2e_reference.py` tasks are the yardstick, against Qwen3.8 on :9931 when it runs. Start long runs detached.

## Code map
- `src/worker.js`: `hermitWorkerMain`, serialised into a classic Blob worker after the SDK (DESIGN.md §3). `SETUP` (overlays the layer), `DRIVER_PY` (the Python driver: one JSON line per step, output through a pipe and a marker), `pypiRoutes`, `listing` (hashes from the MemoryFs, cached per inode version), the ops `boot`, `seed` (incremental), `write`, `remove`, `check`, `run`, `stats`, `pull`, and the terminal's `termOpen`/`termInput`/`termResize`/`termClose`.
- `src/script.js`: v1's sections. Changed: §1 configuration (no Pyodide pins or bundled libraries), §3 `buildSystemPrompt` (Linux environment, `LIBRARY_USES`, `NAMED_TOOLS`), `run_shell` in `agentToolDefs`/`parseToolCalls`/`toolCallAsText` and ```` ```bash ```` fences in `parseReplyText`, `moduleNotFoundHint`/`networkFailureHint`; §5 the Linux worker client (`loadLinuxImages`, `startWorker`, `restartInterpreter`, `runInWorker`); §8 `executeStep` passes `step.lang`; §9 `renderLinuxPanel` and the 🐧 status.
- `src/script.js` §6b (wllama build only): `streamInTab` (streamChat's twin over wllama's `createChatCompletion`), `loadInTabModel`, `loadInTabFromFile`/`loadInTabFromUrl` (`MemBlob`, `downloadGgufToBlob`, `normalizeGgufUrl`), `applyInTabCaps` (the template stands in for the endpoint probe), `inTabLockHint`; hooks in `streamChat`, `ensureReasoningProbe`, `lockConnections`, `renderHeader`, `fillSettingsForm`, `saveSettings`.
- `build.py`: libraries as v1, unkernel (`unkernel_files`, `classic_sdk`), wllama (`wllama_files`, `strip_wllama`), the layer (`update_lock`, `build_layer`, `install_wheel`), notices.
- `spike/`: the feasibility spike (2026-11-27) this app grew from; report in `../reports/hermit-agent-v2-unkernel.md`.

## Docs
- [EXTRAS.md](EXTRAS.md): features added beyond the agent (terminal, demo tasks, run buttons, live numbers), each with its code and how to remove it. Keep it current when you change one.
- [DESIGN.md](DESIGN.md) is the source of truth for what differs from v1; v1's DESIGN.md covers the rest (agent loop, gating, sessions).
- [README.md](README.md): the user-facing page.

## Git & workflow
- Every commit that changes `hermit-agent-v2/` bumps the version in `APP_VERSION` (`src/script.js`), the header badge (`src/index.html`) and the README's status line.
- Subject line: `hermit-agent-v2: vX.Y.Z; <what changed>`. A port from v1 names its source commit.
