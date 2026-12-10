# Java spike: hermit-agent-v2 building Java web apps

The app itself is not changed: the Java build exists only as the patch here.

An experiment, not part of the app. From 2026-12-08 to 2026-12-10, a variant of hermit-agent-v2 with a JDK in its Linux had local models build Java web apps: a backend on the JDK's own HTTP server, SQLite through JDBC, a Vue 3 page, tests and a deployable zip. Everything ran in the browser tab, with the model on a local llama.cpp server.

The question was whether a local model can do realistic Java work in this sandbox, and what the agent needs for it. It can: the best runs produced apps that started from the downloaded zip on another machine and passed independent UI checks. On the long task this took 100 to 185 steps and 30 to 90 minutes.

The model comparison for the last runs (Qwen4-35B-A3B against Qwen3.8-27B, with the exact prompts) is in [../qwen4-35b-a3b-agent-tests.md](../qwen4-35b-a3b-agent-tests.md).

## Try it

The built Java agent is here, zipped and split in two because GitHub refuses files over 100 MB: `hermit-agent-v2-java.zip.001` and `.002` (62 MB each). It is the exact build of the Qwen4 runs.

1. Download both parts and join them:
   - Windows (cmd): `copy /b hermit-agent-v2-java.zip.001 + hermit-agent-v2-java.zip.002 hermit-agent-v2-java.zip`
   - Linux or macOS: `cat hermit-agent-v2-java.zip.00? > hermit-agent-v2-java.zip`
   - 7-Zip opens `hermit-agent-v2-java.zip.001` directly.
2. Unzip it and open `hermit-agent-v2-java.html` (166 MB) from the file in Chrome or Edge. Firefox doesn't work yet. Linux in the tab starts in a few seconds.
3. Settings: your endpoint (OpenAI-compatible, for example a llama.cpp server), Step limit 150, Step timeout 300 s, Reasoning High. Max tokens per reply is already 16384. Autopilot if you don't want to approve each step.

The agent has no network: no Maven or Gradle, only the JDK and the jars listed below. javac takes about 15 s in the emulated CPU, so a build with tests takes minutes. The Preview button in the header shows a server running in the agent's Linux (enter its port). [../qwen4-35b-a3b/java-tracker-task.txt](../qwen4-35b-a3b/java-tracker-task.txt) is a task that worked well, as a template.

SHA-256 of the joined zip: `d5f6247fb56d7f9a4867139c63cc102bcab1c963d6bca0c2db35f1bcefff4cea`; of the HTML: `b5f9361e229f6afa3d9bf7b14763c8d19fb5a6694fe4e64af8a20134e54cfede`.

## What the Java build adds

[java-build.patch](java-build.patch) applies to hermit-agent-v2 as of this commit (from the repo root: `git apply --directory=hermit-agent-v2 reports/hermit-agent-v2-java-spike/java-build.patch`). It changes:

- **build.py**: a `java` build set (core plus OpenJDK 21 without jmods and X11, real curl, quickjs-ng), extra files in the layer (sqlite-jdbc 3.54.1.0, the JUnit console launcher 6.1.3, Vue 3.5.47, acorn and globals for webcheck), zstd level 3 for quick lab builds, and a single output `dist/hermit-agent-v2-java.html` (166 MB; committed only as the split zip above). The page CSP gains `'unsafe-eval'`, which the Preview iframe needs.
- **worker.js**: setup links `java`, `javac` and the other JDK tools (Alpine does this in an install script the build never runs) and removes the base image's fake curl. An `http` operation reaches a server on the guest's 127.0.0.1 through unkernel's `vm.fetch` (vsock, no network), and a vsock listener on port 5151 serves `check-page`.
- **preview.js** (new), index.html, style.css: a Preview pane that shows the app running in Linux in a sandboxed iframe, and the browser side of `check-page`.
- **layer-extra/** (new): `webcheck` (a syntax and undefined-name checker for .html and .js files, on quickjs-ng and acorn, 0.4 MiB) and `check-page` (loads a page from the guest's server in the browser around the tab, runs `--click`, `--fill`, `--select` actions, prints the page text, console errors and the requests made).
- **script.js**: Java, web page, HTTP testing, waiting and server lines in the system prompt, plus the six-point "Building software" block. The rendered prompt is [../qwen4-35b-a3b/java-tracker-system-prompt.txt](../qwen4-35b-a3b/java-tracker-system-prompt.txt).

The fixes the spike found in the app itself are already in hermit-agent-v2: shell steps stop with their whole process group on the time limit, and `./start.sh` counts as naming `start.sh`.

## Runs

All runs were on Autopilot. The tracker task is in [harness/showcase-java.py](harness/showcase-java.py) (`TASKS`), and so are `javaweb` (a todo app) and `shop`. "Download test" means the zip was unpacked on the host (Java 25), started, and checked with the agent's own API test and a separate Playwright click-through the model never saw.

| Run | Model, effort | Task | Steps / time | Download test |
|---|---|---|---|---|
| javaweb-r1..r3 | Qwen3.8-27B, Low | todo app, round 1 | 36, 39, 40 (cap) / 10-21 min | 2 of 3 passed |
| javaweb2-r1..r3 | Qwen3.8-27B, Low | todo app, round 2 (real curl, prompt fixes) | 15, 22, 8 / 5-8 min | 3 of 3, UI checked |
| tracker-r1, r2 | Qwen3.8-27B, Low | tracker, round 3 | 56, 60 / 29, 43 min | API 59/59, 66/66; r2's page broken |
| tracker4-r1 | Qwen3.8-27B, Low | tracker, with webcheck and check-page | 134 / 86 min | API 48/48, UI passed with a dead Move button |
| tracker5-r1 | Qwen3.8-27B, Low | tracker, shell timeout fix and prompt rewrite | 103 / 45 min | API 56/56, UI 8/8 |
| tracker6-r1 | Qwen3.8-27B, Low | tracker | 100 / 43 min | API 63/63, UI 7/7 |
| tracker7-r1 | Qwen3.8-27B, Low | tracker, "Building software" block | 106 / 39 min | API 72/72, UI 12/12 |
| shop8-r1 | Qwen3.8-27B, Low | shop (stock, orders, auth) | 171 / 94 min | harness check only, not download-tested |
| tracker-qwen4-r1 | Qwen4-35B-A3B, `low` | tracker | 134 / 31 min | API 48/48, UI 14/16 |
| tracker-qwen4-r2 | Qwen4-35B-A3B, `xhigh` | tracker | 185 / 65 min | API 81/81, UI 18/18 |
| opus-baseline | Claude Opus 5.5, written by hand | tracker | about 10 turns, 4 guest runs | API 92/92, UI 7/7 + 13/13 |

tracker-qwen4-r2's results.json says the check failed. That was the harness: it looked for the Vue app only in index.html, and this run put it in static/app.js. The check was fixed afterwards.

Each `runs/<run>/` holds:
- `workspace/`: what the agent wrote, sources only (no jars, zips, classes, databases, build folders, or the copied Vue file);
- `run.log`: one line per step, with the first line of code and the end of the output;
- `results.json`: every step with its code and output, plus the final answer;
- `ui-download*.png`: the click-through's screenshots, where one was taken.

[NOTES.md](NOTES.md) is the lab log, round by round: decisions, failures, and what each fix changed.

## Running it

```bash
cd hermit-agent-v2
git apply ../reports/hermit-agent-v2-java-spike/java-build.patch
python3 build.py                           # writes dist/hermit-agent-v2-java.html (a new layer takes minutes)
../benchmark/.venv/bin/python -W ignore ../reports/hermit-agent-v2-java-spike/harness/showcase-java.py --url http://127.0.0.1:8080/v1 \
    --task tracker --timeout 300 --steps 150 --max-steps 250 [--effort high] --shots /tmp/tracker-run
git apply -R ../reports/hermit-agent-v2-java-spike/java-build.patch   # back to the normal app
```

`--effort` sets the agent's reasoning level (`high` sends the template's maximum). The `ui_tracker*.py` scripts are the click-throughs for each run's bundle: start the unpacked bundle on a free port, then pass its URL and a screenshot path. `render_prompt.py` writes the exact system prompt and tool definitions a build sends.
