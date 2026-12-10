# Extras added on 2026-11-28 (for review)

Features added beyond the agent itself while the owner was away ("find other good ideas and implement them, document them for me to later maybe remove"). Each one is tested in `tests/e2e_v2.py` (the scenario named below) and marked in the code with a comment naming its section here. To remove one, take out what its "Code" line lists, the scenario's checks, and its line in README.md; nothing else depends on it, unless noted.

## 1. Terminal

A ⌨️ Terminal button (and Ctrl+`) opens a drawer with bash on a real pty in the same Linux the agent uses, as `user`, in `/workspace`: vi, less, the Python REPL, Ctrl-C and job control work. The drawer can be resized by dragging its bar; hiding it keeps the shell. After Kill or another Linux restart an open terminal gets a new shell by itself.

What you change in the shell becomes yours in the workspace: the worker notices guest changes outside a step and the page pulls them (added like an upload, deletions like yours, the model is told). They are pulled when Linux is idle, before any re-seed and before every step, so a step's diff never contains them. Changes made while a step runs or waits for approval count toward that step (and a rejection rolls them back). The terminal has no network, also not for pip: only an allowed step can reach PyPI.

- Library: xterm.js 6.0.0 and @xterm/addon-fit 0.11.0 (MIT), pinned with SRI in `src/index.html`, inlined by build.py (`CDN_TAGS`), license in `licenses/xterm-6.0.0.txt` and `licenses/manifest.json`. About 0.5 MB of the 70 MB budget.
- Code: worker.js `BASHRC`, `termOpen`/`termInput`/`termResize`/`termClose`, `pull`, the `onChange` hook and `inRun`; script.js the `term` branch in `startWorker`'s onmessage, `schedulePull`/`pullGuestChanges` (and the call at the top of `syncWorkspaceToWorker`), the `source` argument of `addUserFiles`, `terminalLinuxRestarted`/`terminalReconnect` calls in `restartInterpreter`, the "Terminal (v2)" block (`TERM` to `wireTerminalResize`), the wiring in `wireEvents`, the prompt's sentence "The user can open a terminal…"; index.html `#terminalBtn`, `#terminalDrawer`, the xterm tags and `cdn.jsdelivr.net` in the dev CSP's style-src; style.css "The terminal drawer".
- Tested: `terminal`.

Two changes came with it that should stay even without the terminal, since uploads now reach Linux at once: `syncSoon` (an upload or delete syncs to the worker right away when Linux is idle) and the incremental `seed` (writes and removes only what differs, so folders and unchanged files keep their identity).

## 2. Demo task chips

The empty start page offers four one-click tasks that show what Linux adds: "C vs Python" (tcc against Python, timed), "git + tests", "SQLite report" (also adds a sample `sales.csv` as your file) and "Explore this Linux". A click fills the task box; nothing starts by itself.

- Code: script.js `DEMO_TASKS`, `sampleSalesCsv`, `useDemo`, the chips in `buildEmptyState`, the `demo` action in `handleTimelineClick`; style.css `.demo-chips`, `.demo-chip`.
- Tested: `extras`.

## 3. "Open in terminal" on shell steps

A finished shell step's card has ⌨️ Open in terminal: the agent's command goes to your shell's prompt as a bracketed paste, not run, so you can change and rerun it.

- Code: script.js the `to-terminal` button in the card footer, its action in `handleTimelineClick`, `terminalPaste`. Needs §1.
- Tested: `extras`.

## 4. Run a workspace file

`.sh`, `.py`, `.c` and `.lua` files in the workspace tree get a ▶ button that runs them in the terminal (`bash`, `python3`, `tcc -run … -lm`, `lua5.4`), after syncing the workspace so a file just uploaded is there.

- Code: script.js `runCommandFor`, the ▶ button in `renderTreeNode`, the `run-file` branch in the `wsTree` click handler; style.css `.ws-run`. Needs §1 and §3's `terminalPaste`.
- Tested: `extras`.

## 5. Live numbers in the Linux panel

While the 🐧 panel is open it shows, every 1.5 s: uptime, memory in use, processes, load, how many blocks of ARM code the kernel's JIT has compiled to WebAssembly, disk reads, context switches and how many Python processes were started. The kernel's own counters come from the SDK; memory, load and processes from `/proc`, read by a short `sh` the worker runs.

- Code: worker.js the `/proc` part of `stats`; script.js `refreshLinuxLive` and its call in `renderLinuxPanel`; style.css `.linux-live`.
- Tested: `extras`.

## 6. Workspace packages import from anywhere

Shell steps and the terminal run with `PYTHONPATH=/workspace`, so `python3 pkg/tests/test_x.py` imports `pkg` from the workspace, as `run_python` always could. In the first real-model run (Qwen3-8B, git task) the model ran its test file from a subfolder three times, failing each time with ModuleNotFoundError. And when a missing module is a file or folder in the workspace, the step's note now says so and how to run it as a module, instead of suggesting pip.

- Code: worker.js `PYTHONPATH` in the driver's env and in `BASHRC`; script.js the `workspacePaths` argument and branch of `moduleNotFoundHint` (and its call in `executeStep`).
- Tested: `extras` (E2E-PYPATH), unit tests in `reliability.test.mjs` §8.

## 7. Warm-up of the scientific stack (sci build)

Right after boot, a build that has pandas imports numpy, pandas and matplotlib.pyplot in the background (no names are bound in the agent's namespace). The first step that uses them then takes about 1.3 s instead of 15 s. The cost: a step sent in the first ~15 s after a boot waits for the warm-up (its time limit starts when it reaches Python), and the status bar says "warming up". The core build has nothing to warm up and is unchanged.

- Code: worker.js `_warm` in `DRIVER_PY`, the `warm` op; the request queue in `driverRequest` (with `onSent`) should stay even without the warm-up; script.js `WARM_MODULES`, `warmUp` and its call in `restartInterpreter`, `PY.warming` in the status bar, the larger hang guard in `runInWorker`.
- Tested: `sci` ("the scientific stack was warmed up after boot").

## 8. Project page and screenshots

`index.html` is a hand-written project page for v2 (like v1's), for GitHub Pages: what Linux in the tab adds, what is in the file, the price (speed, size, Chromium only), how to start, what leaves the computer. It reuses v1's styles and links v1's logo and font (`../hermit-agent/site/`), and shows the three screenshots in `site/` (WebP, 200 KB together): the tcc run with a real model, the terminal, the Linux panel. Every number on it was measured on 2026-11-28 (boot 1.3 s, 49 MB, tcc 0.27 s); the README shows the same screenshots. Its "model in the tab" section (added later on 2026-11-28, at the owner's request) shows `site/demo-intab.webp`, a screenshot from tests/e2e_wllama.py with Qwen3-4B, and the CPU timings of those runs.

Since v0.1.2 the page opens with recorded runs instead of the tcc screenshot: four MP4s with clickable step chapters (`site/demo-primes|make|git|sqlite.mp4` and their `.jpg` posters, 10.7 MB together), cut by `tests/showcase_video.py` from `tests/showcase.py --frames` runs with Qwen3.5-9B and Gemma-4-12B (2026-11-28, 3 runs per task and model), and a table of those pass rates. `demo-tcc.webp` stays for the README.

- Files: `index.html`, `site/demo-*.mp4`, `site/demo-*.jpg`, `site/demo-tcc.webp`, `site/demo-terminal.webp`, `site/demo-linux-panel.webp`, `site/demo-intab.webp`, the image lines at the top of README.md.
- Not tested automatically; check it in a browser after changes.

## Not extras, for the record

- `tests/showcase.py` runs three Linux tasks against a real model and saves screenshots. It's a test tool, not part of the app. Three runs on 2026-11-28 with Qwen3-8B Q4_K_M (llama.cpp b11531 in WSL on the RTX 5070 Ti, port 9940, 117 tok/s), 2/3, 2/3 and 1/3 passed:
  - C vs Python passed every time (C 0.27 to 0.28 s, Python 1.7 s, both emulated).
  - git passed twice. Run 1 put the repository in the package folder, which the first check missed. Run 3 made the tests pass, then claimed a git log it never ran.
  - SQLite failed every time on the model's own SQL or CSV mistakes; the commands ran as written.
  - No failure was the app's. The model file stays in `~/.cache/hermit-agent-v2/models/` (5 GB, delete at will). A bigger model (Qwen3.8-27B on :9931) is the real yardstick.
- `site/*.webp`: three screenshots for the README (the tcc run above, the terminal, the Linux panel), 200 KB together. Delete them with their lines in README.md if you don't want images in the repo.
