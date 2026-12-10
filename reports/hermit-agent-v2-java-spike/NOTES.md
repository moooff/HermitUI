# hermit-agent-v2 Java spike

The lab notes as they were written during the spike (2026-12-08 to 2026-12-10). The lab's app copy
is java-build.patch here, its results/<run>/ are runs/<run>/; paths in the notes are the lab's.
Build set "java" (build.py), output dist/hermit-agent-v2-java.html.

## Round 1 (2026-12-08/09)

Layer: core + openjdk21-jdk (no jmods, no X11 jre), sqlite-jdbc 3.54.1.0 jar in
/usr/share/java, Vue 3.5.47 global build in /usr/share/javascript/vue. worker.js SETUP links
/usr/lib/jvm/default-jvm and the JDK tools (Alpine does it in an install script the build skips).

Smoke (smoke.py): java -version 0.4 s, javac small file ~15 s, JDBC + HttpServer + wget on
127.0.0.1 work.

Qwen3.8-27B (:9931), task javaweb, 40 steps, 180 s step timeout, max tokens 8192:
- r1 PASS, 36 steps, 581 s, own test.sh 20/20
- r2 PASS, 39 steps, 1074 s, own tests green
- r3 FAIL at the step cap (28/29): 5 cut-off replies, a self-written C HTTP client (busybox wget
  can't PUT/DELETE), a staticstatic path bug, pkill -f killing its own shell
Every run: pkill -f killed its own step; the base image's fake curl (/usr/local/bin/curl, tries
apk add over the network) cost steps. UI checked natively with run 3's classes (ui-check/): add,
toggle, delete work.

## Round 2 decisions (owner, 2026-12-09)

- Real curl goes into the spike image (Alpine curl in the java set; SETUP removes the base's
  /usr/local/bin/curl stub). The task text now says "with curl" instead of "with wget".
- Max tokens per reply 8192 -> 16384 (app default).
- System prompt: use curl for HTTP testing (wget is GET/POST only, don't write an HTTP client),
  start servers with nohup ... & echo $! > server.pid, stop with kill $(cat server.pid), never pkill -f.
- Lab layers use zstd level 3 instead of 19 (19 took ~20 min single-threaded).

## Round 2 results (2026-12-09, frozen-java2.html, 162 MB, layer 105.6 MiB at zstd 3)

Same model, task (now "with curl"), 40 steps, 180 s timeout, max tokens 16384:
- r1 PASS, 15 steps, 333 s, own tests 20/20
- r2 PASS, 22 steps, 503 s, own tests green
- r3 PASS, 8 steps, 295 s, own tests 24/24 (fixed 14 compile errors in one edit)
No cut-off replies, no self-written HTTP client, curl used throughout. All three Vue pages
checked natively in Chromium (add, toggle, delete, no page errors; uicheck.py, ui2-r*.png).
Left over: r1 still killed its own step twice (steps 8, 9; step 8 via pkill -f, to reach the JVM behind a bash run.sh wrapper; r2 used
exec java by itself); r2 lost 4 steps to wait loops shorter than javac's ~15 s. Next prompt
lines if wanted: "exec java in a start script", "wait up to 60 s for a server to answer".

## Round 3: harder task "tracker" (2026-12-09)

Issue tracker (packages, projects/issues/comments, status rules with 409, filters/paging/search,
stats, Vue board), JUnit unit tests + curl API test, build.sh, and a deploy bundle
dist/issue-tracker-1.0.zip (runnable fat jar) that the agent must unpack and test outside the
project. Image adds junit-platform-console-standalone 6.1.3 (/usr/share/java). Prompt adds the JUnit
command, "exec java in a start script", "wait up to 60 s for a server". 150 steps (restarted from 80 after 5 min, owner's call), 300 s timeout,
2 runs, frozen-java3.html (165 MB). Guest has unzip but no zip. After the runs: unpack the bundle
on the host (Java 25) and test API + UI.

### tracker r1: PASS, 56 steps, 1738 s (29 min), 18 shell steps, 2 cut-off replies
Agent's own: 20/20 JUnit, api-test.sh all passed, bundle unpacked to /tmp and tested there.
Download test on the host (Java 25, scratchpad deploy-r1): zip (12 MB) holds issue-tracker.jar
(fat jar, Main-Class it.Main, static/ and every sqlite native inside) + start.sh (exec java -jar).
- java -jar starts in seconds, PORT/DB env vars work, DB created where DB says.
- api-test.sh against it: 59 checks, ALL TESTS PASSED, server stopped afterwards.
  Its usage line is wrong (quotes the command as one string; "$@" needs it unquoted), and it needs
  jq (the guest has it; this host didn't: jq from apt-get download into the scratchpad).
- UI (ui_tracker_r1.py, ui-tracker-r1.png): project + issues created, open->done refused with the
  server's message shown, open->in_progress works, comment added, search works, counts right.
  Flaws: New-issue title input squashed to a few px (priority select takes the row); an issue
  without description would show the literal "<span class=muted>(no description)</span>".
- Not in the zip: README, api-test.sh (deploy users get start.sh + jar only).

### tracker r2: PASS by the harness, 60 steps, 2605 s (43 min), 26 shell steps, 1 cut-off reply
Agent's own: 21/21 JUnit, api-test.sh 66/66, bundle unpacked to /tmp/deploy-proof and tested.
Download test on the host (Java 25, scratchpad deploy-r2): zip holds the fat jar, start.sh
(exec java -jar, PORT/DB_FILE) and README.md. api-test.sh <jar> ran as written: 66/66, no jq
needed, server stopped.
UI: BROKEN as shipped. `api` is a Vue method but the page calls bare api(...) 13 times ->
"api is not defined", nothing loads, no project can be created. The agent's frontend check was
only GET / and GET /vue.global.prod.js -> 200: no browser in the guest, the JS never ran.
With api( -> this.api( patched (served via page.route, jar untouched; ui_tracker_r2.py,
ui-tracker-r2.png): everything works, only allowed moves are offered as buttons (so the server's
move error never shows; delete project with open issues shows the 409 message).

Lesson: the tab can't run frontend JS, so UI bugs pass every test the agent can write.
Options to discuss: a prompt line (no browser here; check every function the page calls is
defined), or a JS engine/linter in the image (node --check only catches syntax; eslint no-undef
would catch this one but needs packages offline).

## Round 4 prep: webcheck (2026-12-09, owner's call: linter + prompt line)

Biome (the obvious linter) is 75 MB unpacked: rejected as too big. Instead webcheck, ~0.4 MiB in
the layer: Alpine quickjs-ng (qjs) + acorn 8.19.0 + globals 17.15.0 (jsDelivr, pinned by version)
+ app/layer-extra/webcheck/webcheck.js (our scope checker, /usr/bin/webcheck wrapper). Checks .js
and inline <script> of .html: syntax errors and names used but never defined (browser/ES globals
and Vue known), with a "write this.X" hint when an object has a member of that name.
Tests (webcheck_test.py, webcheck-tests/): ok.js clean, bad.js 3/3, syntax error found,
tracker-r2 page 12 hits (its 13 bare api() calls), the other 4 agent pages clean. ~0.6-1.1 s/file.
Prompt: web pages line (no browser, run webcheck after every .html/.js change, Vue members via this).
Not yet: an agent run with it. Not covered: Vue template expressions (@click="nam"), wrong
property names, runtime logic.

## Browser in the tab: suggestion (not built)

unkernel's SDK has vm.fetch(url, init): HTTP to the guest's 127.0.0.1:<port> over vsock, no
network. So: a Preview pane = sandboxed iframe (allow-scripts, no allow-same-origin) whose page is
fetched from the guest server via a worker op, with a fetch/XHR shim that relays the page's
requests to the guest the same way and the static assets inlined. Agent tool check_page(path,
actions) loads it hidden, runs clicks/fills, returns console errors, exceptions, failed requests
and the DOM text. Open points: CSP (Vue's runtime template compiler needs unsafe-eval; srcdoc/blob
frames inherit the page's policy), agent JS running on the host side (sandbox + connect-src none
+ shim only to the guest), gating. Chromium in the guest rejected (200 MB, emulated CPU).

## Round 4: Preview pane + check-page prototype (2026-12-09, owner: "let's try the preview pane")

Built in the lab copy (app/src/preview.js appended to script.js by build.py; worker.js ops
http + previewReply + vsock listener on 5151; layer-extra/check-page; index.html button+modal).
- Worker `http` op: unkernel vm.fetch to the guest's 127.0.0.1:<port> (vsock, no network).
- Frame: sandboxed iframe (allow-scripts allow-forms [+allow-modals in the pane]), srcdoc built
  from the guest's HTML with local scripts/styles/images inlined, own CSP (connect-src 'none'),
  shim relaying fetch/XHR to the guest via postMessage (token + source check), console/error
  capture, link navigation, actions (click/fill/select/press/wait, CSS or text=Label), page text,
  JS error messages in the page text counted as errors, per-action request list.
- check-page (guest, Python AF_VSOCK -> CID 2 port 5151): one request at a time, report printed,
  exit 1 on errors. The agent uses it like curl; prompt line added.
- CSP: srcdoc frames inherit the page's policy (verified in Chromium), so the page's script-src
  got 'unsafe-eval' (Vue's runtime template compiler). OWNER DECISION NEEDED for any real build.
Tests (preview_test.py): r2's broken board -> RESULT 2 problems, exit 1, "click -> no requests";
r1's board -> project + issue created through the UI, RESULT ok in ~3 s; no server -> clear
message; visible pane drives r1 (11 requests, no errors; preview-pane.png). e2e_v2.py on the java
build: all checks passed.
Open: gating (check-page works whenever Linux runs, also from background processes; one at a
time), agent run with it, screenshots (the agent can't see images anyway), service-worker-free
multi-page apps (links reload the pane), large assets, WebSockets/EventSource not relayed.

### Round 4 agent run: tracker with webcheck + check-page (2026-12-09, frozen-java4.html, 150-step limit)
- done in 134 steps (51 shell, 76 file actions), 86 min, harness check PASS. Longest run so far.
- check-page used once the bundle was unpacked to /tmp/fresh-deploy (steps 124-128): 3 problems, then 2,
  then ok. index.html wasn't edited in between (steps 125/127 only read it): most likely the agent fixed its own
  selectors/actions. webcheck: never run (not in any step's first 300 chars, not in its scripts).
- 4 steps (56, 63, 84, 90) hit the 300 s step timeout running api-test.sh: ~20 min lost.
- Final answer first came back "unverified" (it cited ./start.sh, which is dist/start.sh) and was resent.
- Download test (host, Java 25): zip unpacked in a fresh dir; start.sh runs; its api-test.sh 48/48 against
  the downloaded jar; Chromium click-through: project, 2 issues, empty-title error, move, comment, search by
  description all PASS, no console errors (results/tracker4-r1/ui-download.png).
- FINDING: api-test.sh kill -9s every process whose args contain issue-tracker.jar (start and cleanup): it
  killed my separately started instance. The "never pkill -f" prompt line was obeyed in letter only.
  Prompt idea: "stop only the PID you started; never kill processes by name or pattern".
Harness changes (lab + repo, uncommitted): per-step live log (kind, first code line, last output line);
--max-steps N presses Continue at the step limit (25 at a time); lab only: --resume DIR.
Verified: v1 e2e_reference --quick --step-limit 1 --max-steps 30: 5/5, every task through Continue;
v2 showcase --task sqlite --steps 2 --max-steps 30: PASS after one Continue.

### Round 5 (2026-12-09): shell timeout fix + prompt rewrite, tracker run 5 (frozen-java5.html)
Changes before the run: shell steps in their own process group, stopped whole on the time limit with a
plain message (also ported to hermit-agent-v2, repo, uncommitted, e2e checks added); prompt lines for
frontend checks (webcheck, check-page on every feature incl. error cases, ui-test.sh), bounded waits,
no pipes into tail, kill only own PID.
Result: done in 103 steps / 45 min (run 4: 134 / 86 min), check PASS. 0 step timeouts (run 4: 4).
- webcheck from step 53 (first with a URL by mistake), check-page from step 55: it found a real Vue mount
  failure (raw {{ }} in the page text) and the agent fixed it; then 5 -> 2 -> clean through the UI.
- Steps 56-66 lost to a check-page BUG: error line numbers were lines of the assembled preview document
  (helper script + inlined Vue shift them). FIXED after the run: lines map back to the page or file
  ("page /, line 9, column 3"); tested.
- Final answer sent back 4x: missingMentionedFiles didn't strip "./" (`./start.sh` never matched
  start.sh). Run 4's send-back was the same bug. FIXED in hermit-agent, hermit-agent-v2 and the lab, unit
  tests added (uncommitted).
- No ui-test.sh (prompt asked for it). api-test.sh stops only its own PID now.
- Download test: zip -> 56/56 API tests against the downloaded jar on host Java 25, my separate server
  untouched; Chromium: create, 3 issues, Start/Done, done->open and open->done refused WITH the server's
  error shown, details move, comment, search: 8/8 PASS (results/tracker5-r1/ui-download.png). Paging UI present.
- webcheck now answers a URL argument with a pointer to check-page (lab).

### Round 6, final run (2026-12-09, frozen-java6.html: check-page line fix, ./ fix, webcheck URL hint)
done in 100 steps / 43 min, check PASS. 0 answers sent back (run 5: 4), 0 step timeouts, 1 failed step
(a file edit). check-page from step 84: 1 problem -> fixed in the next step -> 5x ok; then ui-test.sh written
(check-page based, own PID trap) and run (UI TESTS PASSED); README lists it. webcheck: not run this time.
Download test: zip -> start.sh -> its api-test.sh 63/63 against the downloaded jar (needs jq on the host,
README says so), my separate server untouched. Chromium: 7/7 incl. empty-title error, Start/Done, a stale
move (changed behind the page's back) -> server 409 shown, delete project with open issues -> 409 shown,
comment, search (results/tracker6-r1/ui-download.png). The UI offers only allowed moves; Done cards
have no move buttons (hidden, not dead).
Runs compared: run 4 134 steps/86 min (UI bug: dead Move, no server error), run 5 103/45 (check-page line
bug, 4 send-backs), run 6 100/43 (clean).

### Baseline: the tracker task by Claude Opus 5.5 (2026-12-09, results/opus-baseline/)
Same task text (showcase-java.py "tracker"). Code written by Opus on the host. It was built and
tested in the same guest (frozen-java6.html, JDK 21, the same jars) through results/opus-baseline/guest.py
(uploads the workspace, runs one bash step, saves the changed files).
- Effort: about 10 file-writing turns and 4 guest runs. The first compile passed with -Xlint:all -Werror,
  and all 26 JUnit cases passed on the first run. Fixed while testing: README missing (the bundle step needs
  it); uploads drop the exec bit (chmod); deploy-check.sh exit 143 (set -e and `wait` in the trap);
  a Java 25 native-access warning (`Enable-Native-Access` in the manifest).
- Result: build.sh with 26 JUnit cases green; api-test.sh 92/92, both on a fresh database and from the
  unpacked zip (deploy-check.sh: unzip to /tmp, start.sh with PORT/DB_PATH, then api-test.sh --url). That
  takes 25 s each in the guest, and a full build takes about 2.5 min.
- Host (Java 25): the zip runs. Run 6's UI test passes 7/7, but it is not blind: I had read
  ui_tracker6.py before writing the UI, so the placeholders and button names match it. ui_extra.py passes
  13/13: paging 50+7, the priority filter, rename, drag and drop (a forbidden move shows the 409 reason),
  details (edit, forbidden and allowed moves, empty comment, delete) and a 420 px width. No console errors.
- Compared with run 6: about the same size (Java 1294 vs 1271 lines, index.html 412 vs 376, api-test.sh
  181 vs 179). There are more API checks (92 vs 63), and forbidden moves are reachable in the UI
  (drag and drop, the status list), so the server's error shows. Run 6 shows it only for a stale board.
  There is no ui-test.sh: I tested the UI with Playwright on the host instead.
- Not a fair race: Opus knew the pitfalls of runs 1 to 6, had host Chromium, and needed no tool calls
  to read its own files.

### Round 7 (2026-12-09): "Building software" prompt block (frozen-java7.html), tracker run 7
Prompt: six points, about 650 tokens. Design first (files, data model, endpoints and error answers in the plan);
validation and rules in the service layer with messages that name the cause; whole files, several per reply,
and every build error fixed before the next build; tests from both sides of each rule plus edge cases; pages
for users (show success, the server's own errors, ask before deleting, empty states, plain labels, forbidden
actions reachable when the task wants the server's error, consistent look, 400 px); a requirement check before
the final answer. Removed the old "disabled or hidden" sentence, which point 5 now covers.
Result: done in 106 steps / 39 min, check PASS (run 6: 100 / 43).
- File batching: step 3 wrote 11 files, step 4 wrote 7; first build at step 16 (run 6: 29). Five builds with
  one error each (javac phases). API tests green at step 39 (run 6 about 68); check-page from step 41 (run 6: 84),
  used feature by feature; ui-test.sh written and run (it includes the forbidden open -> done move).
- Final answer: 23 JUnit, api-test.sh 72 checks, ui-test.sh; README with an env table and an API table.
- Download test: zip -> start.sh (PORT, DB_FILE) -> its api-test.sh 72/72 on host Java 25. The zip holds
  only the jar and start.sh, with no README. ui_tracker7.py 12/12: New issue dialog, forbidden moves open->done
  and done->open plus a stale move all show the SERVER's message ("issue #3 can't move from open to done"),
  comment, Escape closes the details, search, status filter, delete refused with the server's message, 420 px ok.
  No console errors. The page looks clearly better than run 6: priority colours, empty columns, a count line.
- BUG (found by looking at the screenshot): after a refused move, moveIssue keeps moving[id] = the page's old
  status and doesn't reload, so a card in Done can show "Open" in its list (the stale case). Prompt point 5
  got one more sentence afterwards: reload after a refusal and don't keep the page's own copy (lab src only,
  not in frozen-java7).
- Still there: kill-by-pattern by other means. Steps 94 and 102-103 scanned /proc/*/cmdline for the jar after
  losing server.pid (step 94 errored; 102-104 listed and then killed its own leftover by PID). No harm this
  time.
- Opus baseline vs run 7: 92 vs 72 API checks, 26 vs 23 JUnit; both UIs show server errors; Opus adds drag
  and drop, paging and success notices; run 7 has no paging UI (fixed limit 100) and no success notices.

### Run 10 (2026-12-09): tracker on Qwen4-35B-A3B (owner's new model, :8080), frozen-java8.html
Server (owner's, Windows llama.cpp b13120): Qwen4-35B-A3B-GSQ-RCO IQ3_XXS + --ple ngram Q8_0 on CPU, --n-cpu-moe 10,
--moe-cache-mib 1536, 64k ctx, KV q8_0, draft-mtp n-max 2. Short test: 194 tok/s decode (158/216 drafts accepted).
Same limits as run 7 (150 steps, 300 s per reply). run10.sh, logs/tracker-qwen4-r1.log, results/tracker-qwen4-r1/.
Result: done in 134 steps / 31 min, check PASS (run 7: 106 / 39). About 13 s per step vs 22.
- First build at step 15 with 1 error (run 7: 7 errors); compiled at step 20, JUnit 29 green by step 39 after real
  debugging (LIKE escaping of _ via small Dbg*.java programs). Its test edits did not weaken them (fullPathWorks checks done->open).
- API tests green at step 51 (48 checks; run 7: 72 at step 39). Many one-function sed reads cost steps.
- check-page usability: text=Comment matched the "Comments (n)" heading, click sent no request (~10 steps lost);
  --press isn't supported (agent tried it). Candidates for the lab tool: exact/role match hint, --press.
- Fresh-unzip proof in the guest failed twice (Python zipfile drops exec bits); fixed via the zip itself (start.sh 0755).
- Step 130 scanned /proc/*/cmdline for the jar (kill-by-name habit), listing only.
- Download test (host Java 25): zip (README.txt, jar, start.sh) -> start.sh with PORT/DB_FILE -> its api-test.sh 48/48.
  ui_tracker10.py 14/16: empty state, add 3 issues, stats, duplicate project 409 shown, comment, open->in_progress->done,
  search, priority filter, edit description + search by it, delete project refused with server message, 420 px, no console errors.
- FAIL (task requirement): forbidden moves are never offered (open offers only In progress, done nothing), and in the
  stale case the 409 message is wiped: moveIssue's catch calls fail(e) and then loadIssues(), which sets error = ''.
  The modal also keeps the old status. So the server's error for a forbidden move is never visible (ui-download-stale.png).
- No README.md in the zip (README.txt instead, fine), Rename button styled as danger, no description field when creating.
Verdict vs Qwen3.8-27B run 7: faster and cleaner Java, better debugging; weaker test breadth (48 vs 72 API) and missed the
"show the server's error" UI requirement that run 7 met.

### Run 11 (2026-12-10): tracker on Qwen4-35B-A3B at reasoning xhigh (owner's call), frozen-java8.html
showcase-java.py got --effort (sets the agent's effort list; "high" = the template maximum, xhigh here; prints what it sends).
Checked first: the server passes reasoning_effort to the template (a bogus value raises), xhigh thinks ~2.7x longer than low.
Result: 185 steps / 65 min (2 Continues), harness check FAIL only because the Vue code is in static/app.js and the check
looks for createApp in index.html (false negative). Run 10 (low): 134 / 31.
- One file per step, edits before the first build; javac green at step 33 (4 tries); JUnit 25 green at step 75;
  build.sh test classpath wrong first (25 "failures"), fixed. api-test.sh only at step 140 (369 lines), 62/80 -> 81/81.
  Fresh-folder proof 81/81. Selectors by id in check-page (no text= trap). No ui-test.sh. Killed only by PID.
- Download test (host Java 25): zip (jar, start.sh, README.txt, no exec bits; README says use bash start.sh) ->
  its api-test.sh with the downloaded jar 81/81. ui_tracker11.py 18/18: empty state, success notices, New issue dialog,
  empty title, duplicate project 409 shown, open->in_progress->done, stale move -> server's 409 message stays visible
  ("issue #3 cannot move from done to in_progress ... done issues are final"), board reloads, empty comment refused,
  comment, search by description, priority and status filters, delete project refused with the server's message, 420 px,
  no console errors. Tests not weakened (api-test has open->done and done->open 409 checks).
- Small bug: the project picker shows "Alpha (0)" after adding issues (list not reloaded; API says 3).
  Forbidden moves are still not offered in the move list (the server's message appears only in the stale case).
- Size: Java 2351 lines (run 10: 1264), app.js+index.html 459.
Verdict: xhigh fixed run 10's UI bugs and gave the broadest API suite so far (81 vs run 7's 72), at about 2x the time.
- After run 11: the tracker/shop/javaweb checks accept createApp in static/*.js too (has_vue_app in showcase-java.py); run 11 would pass with it.
