# HermitUI Agent v2

A supervised AI agent with a real Linux system inside your browser tab. The agent writes Python and shell commands; a Linux kernel compiled to WebAssembly runs them, with Alpine Linux programs, Python 3.14, bash, git, sqlite3 and a C compiler. You approve what changes your files. Nothing is installed on your computer, nothing is uploaded except the requests to the model endpoint you choose, and nothing is kept when you close the tab.

Status: v0.1.1, a prototype (2026-11-28). It is the sibling of [HermitUI Agent](../hermit-agent/README.md) (v1), which runs Python with Pyodide and remains the stable one.

![A real model (Qwen3-8B) writes a prime sieve in C, compiles it with tcc and times it, all inside the tab](site/demo-tcc.webp)

![The terminal: bash on the same Linux, with tcc, Python 3.14, git and sqlite3](site/demo-terminal.webp)

![The Linux panel: kernel, boot times, programs, packages and live numbers](site/demo-linux-panel.webp)

## What is different from v1

- Real Linux: processes, pipes, threads, a shell. `subprocess`, `os.system` and `multiprocessing` work, and so do shell scripts, `make`, `git` and test suites.
- A shell tool next to Python: the agent can run `bash` commands (`run_shell`), compile C with `tcc`, query with `sqlite3` and `jq`.
- A terminal for you: the Terminal button (or Ctrl+`) opens bash on the same system, on a real pty, so vi, less, the Python REPL and Ctrl-C work. Files you change there count as yours.
- A stronger sandbox: the agent's code is a Linux process inside a kernel inside WebAssembly. It cannot reach the page's JavaScript, and the system has no network: no host name resolves.
- pip, when you allow it: with Allow network re-runs on in Settings, a step that runs `pip install` is held, and you can let it reach PyPI (and only PyPI) for that step.
- A timeout interrupts the step instead of killing everything: Python gets a KeyboardInterrupt and the variables stay.
- The cost: the processor is emulated. Plain Python runs about ten times slower than on a PC, and importing pandas or matplotlib the first time takes several seconds.

## Use it

1. Download `dist/hermit-agent-v2.html` (49 MB) and open it in Chrome or Edge, version 137 or newer. It works from your disk; no server is needed. Firefox needs `javascript.options.wasm_js_promise_integration` turned on in `about:config` and is much slower; Safari is untested.
2. Wait about two seconds while Linux boots. The status bar shows "Linux idle"; click it, or the "Linux in this tab" badge, for the kernel version, boot times, programs, packages and the kernel's boot log.
3. Open Settings and enter an OpenAI-compatible endpoint: a local llama.cpp, Ollama or LM Studio server, or a cloud API. A model with tool calling works best.
4. Add files to the workspace if the task needs them, describe the task and press Start, or pick one of the demo tasks on the start page.
5. Open the Terminal to look around yourself: `ls`, `git log`, `python3`, `tcc -run file.c`. A ▶ next to a `.sh`, `.py` or `.c` file in the workspace runs it there, and a finished shell step's ⌨️ Open in terminal puts the agent's command at your prompt.

For pandas, numpy, matplotlib and seaborn use `dist/hermit-agent-v2-sci.html` (95 MB), a release download that is not in the repository. Its first step that imports pandas and matplotlib takes about 15 seconds.

### The model in the tab too

`dist/hermit-agent-v2-wllama.html` (52 MB) also carries an inference engine ([wllama](https://github.com/ngxson/wllama), llama.cpp in WebAssembly). In Settings, set "Model runs" to "In this tab" and pick a `.gguf` file, or paste a link (`hf:user/repo/file.gguf` works) to download one into memory. Then no endpoint is needed and nothing leaves the tab: once the first task starts, the tab can't connect anywhere at all.

- Pick an instruct model whose chat template knows tool calls: Qwen3 4B or larger, or Gemma 4. Qwen3-1.7B manages short tasks but makes mistakes (in one run it wrote the wrong text into a file); 0.6B answered without running anything.
- WebGPU makes it usable. Without it the model runs on the CPU, on one thread when the file is opened from disk, and a 1.7B model takes minutes for the first step (about 4,000 tokens of instructions) and writes about 5 tokens a second. Served with COOP/COEP headers (`../benchmark/serve.py`), the CPU path uses all cores.
- The model's memory comes on top of Linux's 1 GB: a 4B model at Q4 needs about 3 GB more.

### Tasks to try

- "Write a C program that counts the primes below ten million with a sieve, compile it with tcc, time it, then do the same in Python and compare."
- "Create a git repository here, write a small Python package with tests, run the tests with unittest, and commit the result. Show me the git log."
- "Load data.csv into SQLite with the sqlite3 command, answer these questions with SQL, and write the results to report.md." (upload a CSV first)
- "Write a bash script that renames every photo in the workspace by its date, test it on copies first."
- "Make an Excel workbook and a Word document summarising data.csv." (openpyxl and python-docx are installed)

## Limits

- Chromium-based browsers only, for now.
- Slow CPU work: the agent is told to work on samples and keep loops lean. Compiled C (tcc) is the fast path.
- No internet. Only PyPI can ever be reached, and only for a step you allow. A package needs a pure-Python wheel or a `musllinux_1_2_aarch64` one; nothing builds from source.
- What pip installs, and the variables, last until Linux restarts (Kill, Stop, a rewind, an import). Files in `/workspace` are kept by the app and survive restarts.
- The kernel (unkernel) is young, fast-moving software; this app pins one version of it.

## How it works

The page starts a worker that inflates three images embedded in the file: the kernel ([unkernel](https://github.com/pithings/unkernel) 0.2.0, Linux 7.3), unkernel's Alpine Linux base, and a layer with Python and the tools, which a setup step lays over the base. `/workspace` is a file system in the worker's memory that the guest mounts; the app reads what each step changed from there, outside the guest, and holds risky changes for your approval as v1 does. One long-lived Python process runs the agent's steps. [DESIGN.md](DESIGN.md) has the details, and [`../reports/hermit-agent-v2-unkernel.md`](../reports/hermit-agent-v2-unkernel.md) the feasibility study it grew from.

## Build and test

```bash
python3 build.py                                          # both builds (needs tar and mkfs.erofs)
node tests/run.mjs                                        # unit tests
../benchmark/.venv/bin/python -W ignore tests/e2e_v2.py   # the built file in Chromium
```

See [tests/README.md](tests/README.md) and [AGENTS.md](AGENTS.md). The extras added on 2026-11-28 (terminal, demo tasks, run buttons, live numbers) are listed in [EXTRAS.md](EXTRAS.md), each removable on its own.

## License

HermitUI is under the GNU Affero General Public License v3. The built file contains third-party software under its own licenses: the Linux kernel and Alpine's base system (GPL-2.0), unkernel's SDK (MIT), Alpine's packages and the page's libraries. Their notices and where to get their source are inside the file (the `thirdPartyLicenses` block at its end).
