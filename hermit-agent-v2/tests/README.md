# Tests

## Unit tests

```bash
node tests/run.mjs
```

Every `*.test.mjs` file imports `extract.mjs`, which slices the functions and constants listed in `FUNCS`/`CONSTS` (and `LIBRARY_USES`) out of `src/script.js` and evaluates them in isolation, so the tests run the shipped code. They were copied from v1 (`../hermit-agent/tests/`) and adapted: Pyodide's package tests (`bundled.test.mjs`, part of `reliability.test.mjs`) are gone, and v2's prompt, `run_shell`, the bash fence and the new hints are tested in `agent.test.mjs`, `tools.test.mjs` and `reliability.test.mjs` §8.

The slicer counts braces: an unbalanced `{` or `}` inside a sliced function's string, regex or comment breaks every test file ("Identifier … has already been declared"). Write `\x7b`/`\x7d` there.

## End-to-end: `e2e_v2.py`

```bash
python3 build.py
../benchmark/.venv/bin/python -W ignore tests/e2e_v2.py                  # ~1 min
../benchmark/.venv/bin/python -W ignore tests/e2e_v2.py --pypi           # + a real pip install (internet)
../benchmark/.venv/bin/python -W ignore tests/e2e_v2.py --app dist/hermit-agent-v2-sci.html
E2E_ONLY=boot,timeout ../benchmark/.venv/bin/python -W ignore tests/e2e_v2.py
```

Opens the built file from `file://` in Playwright's headless Chromium against `mock_openai.py` (v1's scripted endpoint: replies are picked by a keyword in the task, `/tools/v1` reports tool support). Scenarios:

| Name | What it checks |
|---|---|
| boot | Linux boots; kernel, machine and Python version; boot timings; the kernel console; the status bar; the Linux panel |
| native | run_shell (uname, /etc/alpine-release, the user, the uploaded file), tcc -run and tcc -o, subprocess and threads, sqlite3/jq/lua, a nonzero exit status, file origins |
| bashfence | the text protocol: a ```` ```bash ```` fence runs in the shell |
| timeout | an endless loop is interrupted and the variables survive; a step that ignores SIGINT loses its Python process, the next step is told, Linux isn't rebooted; a shell step on the time limit stops with its pipe and background processes (output kept, a plain message), while an earlier step's server keeps running |
| shellrisk | `rm` of the user's file in the shell is held; reject rolls it back |
| net | example.com doesn't resolve; pip's request to PyPI is recorded and holds the step; without `--pypi` it is approved without network, with `--pypi` it is re-run with network and the package imports |
| export | the transcript writes shell steps as bash; import keeps `lang`; the session goes on |
| terminal | bash on a pty in the drawer: a prompt in /workspace, uname and tty, Ctrl-C, the Python REPL; files written and deleted in the shell become the user's; a following step sees them and its changes are only its own; after Kill the terminal reconnects |
| extras | EXTRAS.md §2 to §5: demo chips (and the SQLite demo's sales.csv), ▶ on a .sh file runs it in the terminal, Open in terminal pastes a step's command without running it, the Linux panel's live numbers update |
| sci | only with the sci build (skipped otherwise): pandas reads the CSV, a matplotlib figure is captured as figures/step-N-K.png |

Timings (page to idle, boot phases, task durations) are printed and written to `tests/results/e2e_v2-<time>.json` (gitignored). The page's CSP blocks `eval`, so the waits poll `page.evaluate()`.

Chromium only: Firefox has no JSPI by default (the spike measured it with the pref: every check passed, about 8 times slower).

## The in-tab model: `e2e_wllama.py`

```bash
python3 build.py --only wllama
../benchmark/.venv/bin/python -W ignore tests/e2e_wllama.py --serve                       # Qwen3-1.7B, served, all cores
../benchmark/.venv/bin/python -W ignore tests/e2e_wllama.py --gguf ../benchmark/models/Qwen3-4B-Q4_K_M.gguf --serve
../benchmark/.venv/bin/python -W ignore tests/e2e_wllama.py                               # file://, the file picker, one thread (slow)
```

DESIGN.md §11. Checks that the core build carries none of the in-tab code, then loads a real GGUF (`../benchmark/models/`, from `../benchmark/download_models.py`) into `dist/hermit-agent-v2-wllama.html`: from `file://` through the file picker, or with `--serve` from `../benchmark/serve.py` (http with COOP/COEP, so wllama gets threads) through the URL field, which tests the download path. Then: the header, the context size and the tool protocol come from the model; two tasks on Autopilot (`shell`: `uname -m`; `python`: 2**100 into result.txt), checked in the step output and the workspace; once a task starts, the lock is `connect-src blob: data:` and a fetch to the internet fails. `--gpu` drives Windows Edge over CDP for WebGPU (the benchmark's launcher; needs Windows mounted under /mnt/c). Per-step stats (prompt, cached, tok/s, time to first token) are printed and written to `tests/results/e2e_wllama-<time>.json` with a screenshot. Task results depend on the model; the plumbing checks don't.

## Showcase with a real model: `showcase.py`

```bash
../benchmark/.venv/bin/python -W ignore tests/showcase.py --url http://127.0.0.1:9931/v1 [--model NAME] [--task primes,git,sqlite,make] [--headed]
    [--timeout 60] [--steps 25] [--max-steps 0] [--frames --viewport 1600x1000 --zoom 1.12 --dark]
python3 tests/showcase_video.py <run>/<task>-frames out.mp4 [--ffmpeg PATH] [--max 30]
```

Four tasks that need Linux, run on Autopilot against a real endpoint: `primes` (a sieve in C with tcc against the same in Python, timed, into report.md), `git` (a small package with unittest tests, committed to a new repository), `sqlite` (a CSV loaded with the sqlite3 tool, revenue queries, report.md) and `make` (a C tool in three files with a Makefile, built with make and tested against wc by a bash script, committed to git). Each is checked in the workspace afterwards. Screenshots of the timeline and the Linux panel, and results.json (steps, times, answers), go to `tests/results/showcase-<time>/`. Results depend on the model; a run takes minutes per task. While a task runs, each finished step is logged with its kind, first line of code and last line of output. `--steps` is Settings → Step limit; `--max-steps N` presses Continue at the limit (25 steps at a time, up to N in all) instead of ending the task there.

The project page's videos come from here. `--frames` records every task as JPEG frames (a CDP screencast, sent only when the page changes) with a log of the agent's state; `--zoom` enlarges the UI with CSS zoom, since a device scale factor makes the screencast send CSS-pixel frames. `showcase_video.py` cuts a recording into an H.264 MP4 at 30 fps: typing plays at 3x, the model writing at 1.5x and a running command at 2.5x, each step's span capped, and `--max` squeezes a cut that is still too long. It writes the last frame as the poster (`out.jpg`) and prints the chapter list (video second, step, what it did) for `CHAPTERS` in `index.html`. It needs an ffmpeg with libx264; `pip install imageio-ffmpeg` brings one (Playwright's only encodes VP8).
