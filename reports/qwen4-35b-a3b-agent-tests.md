# Qwen4-35B-A3B as an agent model: first tests

A test, not a recommendation yet. On 2026-12-09 and 2026-12-10 the new Qwen4-35B-A3B (a mixture of experts with about 3B active parameters) drove both agents: hermit-agent v1 on its short reference tasks, and a lab build of hermit-agent-v2 on one long Java task. The baseline is Qwen3.8-27B (dense), which has driven every earlier run ([hermit-agent-model-runs.md](hermit-agent-model-runs.md)).

Each long-task row is a single run, so read those numbers as a trend. The exact prompts the model saw are in [qwen4-35b-a3b/](qwen4-35b-a3b/), described under [The prompts](#the-prompts).

## Results at a glance

| Question | Answer |
|---|---|
| Short tasks (27 tasks, 3 passes each) | As good as Qwen3.8-27B: 79/81 at Low. About twice as fast per pass. |
| Does more reasoning help on short tasks? | No. Literal `high`: 78/81, 12 instead of 10 minutes, 62k instead of 38k completion tokens. |
| Long task (Java issue tracker, 150+ steps) at Low | Faster than Qwen3.8-27B (31 vs 39 min) but the result has UI bugs that break a stated requirement. Qwen3.8-27B at Low built it cleanly. |
| Long task at xhigh | The best result of any local model so far (81/81 API checks, 18/18 UI checks), but it took 65 minutes. |
| Recurring weakness | It saves a chart to a file although the user said "I don't need a file", so no chart shows (3 of 6 runs). |

## Setup

- GPU: RTX 5070 Ti (16 GB), Windows llama.cpp b13120, one slot, 64k context, KV cache q8_0.
- Model: `Qwen4-35B-A3B-GSQ-RCO-IQ3_XXS` (two GGUF parts) with the n-gram table `Qwen4-35B-A3B-ngram-Q8_0.gguf` kept on the CPU.
- Server flags:
  ```
  llama-server -m Qwen4-35B-A3B-GSQ-RCO-IQ3_XXS-00001-of-00002.gguf --ple Qwen4-35B-A3B-ngram-Q8_0.gguf
    -ot per_layer_token_embd=CPU --load-mode mmap --lazy-mode on -ngl 99 --n-cpu-moe 10 --moe-cache-mib 1536
    -c 65536 -fa on -ctk q8_0 -ctv q8_0 -np 1 --spec-type draft-mtp --spec-draft-n-max 2 --port 8080
  ```
- Speed on a short prompt: 194 tok/s decode and 245 tok/s prompt processing; 158 of 216 draft tokens accepted. Three things make it fast: only about 3B parameters run per token, the IQ3 weights are small, and MTP speculative decoding guesses the next tokens.
- Reasoning levels in Qwen4's chat template: `xhigh`, `high`, `low`, `off`. When nothing is sent the template uses `high`. The server passes `reasoning_effort` through to the template; a value the template doesn't know raises an error. On a math question `xhigh` thought about 2.7 times longer than `low`.
- The agents' High setting sends the template's maximum, which is `xhigh` here. For the literal `high` run on the short tasks, a lab copy of the build wrapped `buildReasoningParams`; a browser check confirmed it sent `{"reasoning_effort":"high"}`.
- Both apps were run headless in Chromium from frozen copies of the build, on Autopilot, through the repo's test harnesses.

## Short tasks: hermit-agent reference suite

`hermit-agent/tests/e2e_reference.py --tool-mode native --runs 3`: 27 tasks, from CSV processing and charts to Excel, Word, PDF and QR codes. The app's defaults applied: 20 steps per task, 60 s per step, 8192 tokens per reply.

| Model, effort | Passed | Time | Steps | Completion tokens |
|---|---|---|---|---|
| Qwen4-35B-A3B, `low` | 79/81 (98 %) | 10 min (3 passes) | 268 | 38k |
| Qwen4-35B-A3B, `high` | 78/81 (96 %) | 12 min (3 passes) | 300 | 62k |
| Qwen3.8-27B, Low (earlier run) | 27/27 | 7.0 min (1 pass) | | |
| Gemma-4-12B (earlier) | 43/45 | | | |
| Qwen3.5-9B (earlier) | 46/54 | | | |

The failures:

- **chart shown (plt.show)**: passed 1 of 3 at `low` and 2 of 3 at `high`. The prompt is "Show me a line chart of the total per month in monthly.csv, with markers and a title. I don't need a file, just show it to me." In a 5-run rerun with the code logged on failure (4/5 passed), the failing step was `plt.savefig("monthly.png", dpi=150); plt.show()`. The agent doesn't also show a figure the model saved with `savefig` (by design, since that figure was meant as a file), so no chart appears. Qwen3.8-27B never did this. A likely cause is a line in the system prompt: "call plt.savefig("name.png") before plt.show() when the user wants a file". The model seems to copy the example without the condition.
- **data processing** (`high`, 1 run): `KeyError: 'total'`, the known column-name miss that other models show too.
- **pdf report** (`high`, 1 run): the item names were missing from the PDF's table, while the answer said they were there. A real mistake.

On these tasks more reasoning only costs tokens. Low is the right setting.

## Long task: a Java issue tracker in hermit-agent-v2

The task asks for a full web app: Java 21 (JDK and the SQLite JDBC driver only, no frameworks), a layered package structure, status rules enforced by the server (409 for a forbidden move), a REST API with filters and paging, a Vue 3 page that shows the server's errors, JUnit tests, a curl-based API test script, a build script, and a deployable zip that must be proven by unpacking it in a fresh folder. The full text is in [qwen4-35b-a3b/java-tracker-task.txt](qwen4-35b-a3b/java-tracker-task.txt).

It ran in a lab build of hermit-agent-v2, kept as a patch in [hermit-agent-v2-java-spike/](hermit-agent-v2-java-spike/). That build adds OpenJDK 21, the SQLite JDBC driver, JUnit and Vue to the Linux layer, plus two lab tools: `webcheck` (a JavaScript syntax and undefined-name checker) and `check-page` (loads a page in the browser around the tab and runs clicks and form fills against it). Limits: 150 steps at first, Continue pressed up to 250, 300 s per step, 16384 tokens per reply.

Each result was checked outside the agent. I downloaded the zip, started it on the host with Java 25, ran the agent's own API test against it, and clicked through the page with a separate Playwright script that the model never saw.

| | Qwen3.8-27B, Low (run 7) | Qwen4-35B-A3B, `low` (run 10) | Qwen4-35B-A3B, `xhigh` (run 11) |
|---|---|---|---|
| Steps / time | 106 / 39 min | 134 / 31 min | 185 / 65 min |
| Time per step | about 22 s | about 13 s | about 21 s |
| JUnit tests | 23 | 29 | 25 |
| Agent's own API checks, from the downloaded zip | 72/72 | 48/48 | 81/81 |
| Independent UI click-through | 12/12 | 14/16 | 18/18 |
| Server's error shown for a forbidden move | yes | no | yes |
| Java lines (main code) | 1,282 | 1,264 | 2,351 |

The API counts are each model's own test scripts, so they measure how thoroughly each model tested, not one shared standard.

Run 10 (`low`) wrote cleaner Java than Qwen3.8 (1 compile error against 7) and debugged well: it tracked a LIKE-escaping bug down with small test programs. But the page never lets the user try a forbidden move, and when a move fails because the page is out of date, the server's 409 message is shown and then wiped by the reload that follows. The task explicitly asks for that message. It also tested less (48 API checks).

Run 11 (`xhigh`) fixed exactly those points. The stale move shows the server's message ("issue #3 cannot move from done to in_progress ... done issues are final"), and every control gives feedback. Its API test was the broadest of all runs. One small bug remained: the project picker shows "Alpha (0)" after issues were added, because the list isn't reloaded. Like run 10, it offers only allowed moves in the move list, so the server's refusal shows only in the stale case. The zip lost its exec bits; the README says to start it with `bash start.sh`.

For comparison, Claude Opus 5.5 wrote the same task by hand in the same guest: 26 JUnit tests and 92 API checks. That was not a fair race, because it knew the pitfalls of the earlier runs.

Caveat on the comparison: run 7 used the lab prompt one sentence shorter than runs 10 and 11 (point 5 of the "Building software" block gained "After a refused action, reload what it touched from the server as well..." after run 7 showed a stale-state bug). Everything else was identical.

## Why the internet says the 35B-A3B beats the dense 27B

Most of it comes from Qwen's launch chart, which the blog posts repeat. On that chart the MoE wins 10 of 12 benchmarks, ties one and loses GPQA (86.9 vs 89.2). The big gaps are on agent and coding benchmarks:

| Benchmark (vendor chart) | Qwen4-35B-A3B | Qwen3.8-27B |
|---|---|---|
| DeepSWE v1.1 | 61.8 | 42.2 |
| Terminal Bench 4.1 | 21.2 | 5.6 |
| NL2Repo | 51.7 | 42.3 |
| APEX-Agents v1.1 | 59.0 | 47.5 |
| AutomationBench-AA | 57.9 | 48.2 |
| HealthBench Professional | 47.4 | 29.8 |
| GPQA | 86.9 | 89.2 |

Other reasons people give:

- Speed. Only about 3B of the 35B parameters run per token, so it decodes two to three times faster (about 175 tok/s against 75 on an RTX 5090, from different testers), and a one-layer MTP head is built in.
- Price on hosted APIs: about $0.06 / $0.36 per million input/output tokens against $0.50 / $3.00.
- A newer architecture: a 20B hashed n-gram embedding table that can live on the CPU or SSD, sparse attention, and a native 1M context.

Where the 27B still wins, by those same sources:

- The only independent agent test I found, Plotly's data-analysis exam (43 questions, one run), scored the 27B 38/43 and the 35B-A3B 34/43. The 35B-A3B was about 3.5 times faster and about a tenth of the cost.
- GPQA, the pure reasoning test, on the vendor's own chart.
- Size: the 27B's 4-bit file is about 16.5 GB, the 35B's about 36 GB including the n-gram table.

How that fits what we measured:

- Speed: confirmed, about twice as fast per step and per suite pass.
- Short agent tasks: on par, not better. Both are near the top of this suite.
- Long agent work: the vendor's agent gains did not show up at Low. They did at xhigh, which matches the vendor's own advice to keep xhigh for hard tasks. Artificial Analysis also reports that it is very verbose at xhigh (about 14 minutes per task against a 5-minute class median); our run 11 took 65 minutes against 39.
- Quantization: our model is IQ3_XXS. Unsloth's numbers for their own IQ3_XXS cost only about 0.5 points against BF16, so the quant probably doesn't explain much. No source compared how the two models degrade at 3 bits.

The benchmarks the vendor highlights (DeepSWE, Terminal Bench) run with the model's maximum reasoning, as far as the posts say. Comparing the 35B-A3B at Low with the 27B at Low, as most local setups would, gives a different picture from the chart.

## The prompts

Everything the model saw at the start of each task, as rendered by the frozen builds with the harness's settings:

| File | What |
|---|---|
| [java-tracker-task.txt](qwen4-35b-a3b/java-tracker-task.txt) | the user message of the Java task (runs 7, 10, 11) |
| [java-tracker-system-prompt.txt](qwen4-35b-a3b/java-tracker-system-prompt.txt) | system prompt of the lab build used for runs 10 and 11 (300 s steps, network off) |
| [java-tracker-tools.json](qwen4-35b-a3b/java-tracker-tools.json) | the 12 tool definitions sent with it (native tool calls) |
| [reference-suite-system-prompt.txt](qwen4-35b-a3b/reference-suite-system-prompt.txt) | system prompt of hermit-agent v1 in the reference suite (60 s steps) |
| [reference-suite-tools.json](qwen4-35b-a3b/reference-suite-tools.json) | its 11 tool definitions |

The reference suite's 27 task prompts and checks are in [hermit-agent/tests/e2e_reference.py](../hermit-agent/tests/e2e_reference.py) (`TASKS`).

The Java system prompt is hermit-agent-v2's prompt plus lines that exist only in the lab build. They are the part written for this kind of task:

- "Java (spike build)": the JDK, no Maven or Gradle and no network, where the JDBC driver, Vue and JUnit are, and that javac takes about 15 s in the emulated CPU, so it should run few, larger builds.
- "Web pages": run `webcheck` after every change to an .html or .js file, then test each feature in the browser with `check-page`, including the error cases, and keep those checks in `ui-test.sh`.
- "HTTP testing" (use curl) and "Commands that can wait" (give every wait a limit; write long output to a file instead of piping it into tail).
- "Background servers": start with `nohup ... & echo $! > server.pid`, stop only by that PID, never by name or pattern.
- "Building software", six points of about 650 tokens: design first; rules and validation in the service layer, with error messages that name the cause; whole files, several per reply, and fix every build error before the next build; test every rule from both sides; pages for users (show success, show the server's own error, reload after a refusal, ask before deleting, plain labels, forbidden actions reachable when the task wants the server's error); and check the task sentence by sentence before the final answer.

The reasoning effort was sent as `reasoning_effort` in each request: `low` for runs 7 and 10 and the first suite pass, `xhigh` for run 11, and `high` for the second suite pass.

## Open

- Repeat the long task at Low on Qwen4 to see whether run 10's bugs were bad luck.
- Run Qwen3.8-27B at xhigh on the long task, for a fair high-effort comparison.
- Reword the `savefig` line in hermit-agent's system prompt so it can't be copied as an example, and rerun the chart task.

The Java spike (the lab build as a patch, the harness, every run's generated code, logs and the lab notes) is in [hermit-agent-v2-java-spike/](hermit-agent-v2-java-spike/). The reference-suite runs' logs stayed in the local lab.

## Sources

- Qwen4-35B-A3B vs Qwen3.8-27B (benchmark chart read-out): https://dev.to/hassann/qwen4-35b-a3b-vs-qwen38-27b-is-the-moe-actually-better-56l1 and https://apidog.com/blog/qwen-4-35b-a3b-vs-qwen-3-8-27b/
- Plotly data-analysis exam: https://plotly.com/blog/qwen4-35b-a3b-plotly-data-analytics-bench/
- Architecture, quant table, speed and Artificial Analysis numbers: https://agentspulse.github.io/tutorials/qwen-4-35b-a3b-benchmarks/
