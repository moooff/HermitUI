// Phase 2a: line diffs, observation elision, retry classification, the context gauge,
// upload warnings, the package list and package errors, folder walking for uploads.
// Run: node tests/reliability.test.mjs
import { readFileSync, existsSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { check, section, report } from "./check.mjs";
import X from "./extract.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const apply = (ops, side) => ops.filter(o => o.op !== side).map(o => o.text).join("\n");

section("1. lineDiff — correct and minimal");
{
    const same = X.lineDiff("a\nb\nc", "a\nb\nc");
    check("identical text: only context lines", same.length === 3 && same.every(o => o.op === " "));
    const ins = X.lineDiff("a\nc", "a\nb\nc");
    check("one inserted line", JSON.stringify(ins) === JSON.stringify([{ op: " ", text: "a" }, { op: "+", text: "b" }, { op: " ", text: "c" }]), JSON.stringify(ins));
    const del = X.lineDiff("a\nb\nc", "a\nc");
    check("one deleted line", del.filter(o => o.op === "-").map(o => o.text).join() === "b" && del.filter(o => o.op === "+").length === 0);
    const rep = X.lineDiff("x = 1\ny = 2\n", "x = 1\ny = 3\n");
    check("a changed line is removed and added", rep.filter(o => o.op === "-")[0].text === "y = 2" && rep.filter(o => o.op === "+")[0].text === "y = 3");
    check("empty to text", apply(X.lineDiff("", "a\nb"), "-") === "a\nb" && apply(X.lineDiff("", "a\nb"), "+") === "");
    check("text to empty", apply(X.lineDiff("a\nb", ""), "+") === "a\nb");
    check("a newline both texts end with is no extra line", X.lineDiff("a\nb\n", "a\nc\n").length === 3);
    check("…but a newline only one side has is a difference", X.lineDiff("a\n", "a").some(o => o.op !== " "));

    // Fuzz: the ops always rebuild both sides; on small inputs the number of kept lines
    // equals the longest common subsequence (Myers is minimal).
    let seed = 7;
    const rnd = (n) => { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed % n; };
    const lcs = (a, b) => {
        const dp = Array.from({ length: a.length + 1 }, () => new Array(b.length + 1).fill(0));
        for (let i = 1; i <= a.length; i++) for (let j = 1; j <= b.length; j++) dp[i][j] = a[i - 1] === b[j - 1] ? dp[i - 1][j - 1] + 1 : Math.max(dp[i - 1][j], dp[i][j - 1]);
        return dp[a.length][b.length];
    };
    let rebuilt = true, minimal = true;
    for (let t = 0; t < 300; t++) {
        const a = Array.from({ length: rnd(12) }, () => "abcde"[rnd(5)]);
        const b = Array.from({ length: rnd(12) }, () => "abcde"[rnd(5)]);
        const ops = X.lineDiff(a.join("\n"), b.join("\n"));
        if (apply(ops, "+") !== a.join("\n") || apply(ops, "-") !== b.join("\n")) rebuilt = false;
        if (a.length && b.length && ops.filter(o => o.op === " ").length !== lcs(a, b)) minimal = false;
    }
    check("fuzz: ops rebuild the old and the new text (300 cases)", rebuilt);
    check("fuzz: the diff is minimal (kept lines = LCS)", minimal);
    const big = X.lineDiff("a\n".repeat(50) + "x", "b\n".repeat(50) + "x", 10);
    check("past maxD: still correct, as remove + add", apply(big, "+") === "a\n".repeat(50) + "x" && apply(big, "-") === "b\n".repeat(50) + "x");
}

section("2. diffHunks — context, merging, line numbers");
{
    const old = Array.from({ length: 30 }, (_, i) => "line " + (i + 1)).join("\n");
    const neu = old.replace("line 5\n", "line five\n").replace("line 25\n", "");
    const h = X.diffHunks(X.lineDiff(old, neu), 3);
    check("two far-apart changes make two hunks", h.hunks.length === 2, h.hunks.length);
    check("counts", h.added === 1 && h.removed === 2, [h.added, h.removed]);
    check("first hunk starts 3 lines before the change", h.hunks[0].oldStart === 2 && h.hunks[0].newStart === 2, [h.hunks[0].oldStart, h.hunks[0].newStart]);
    const first = h.hunks[0].lines;
    check("context, -, +, context", first.map(l => l.op).join("") === "   -+   ", first.map(l => l.op).join(""));
    check("line numbers follow each side", first[3].oldNo === 5 && first[3].newNo === 0 && first[4].newNo === 5 && first[4].oldNo === 0);
    const second = h.hunks[1].lines.find(l => l.op === "-");
    check("…and stay right after the first change", second.oldNo === 25, second.oldNo);
    const near = X.diffHunks(X.lineDiff(old, old.replace("line 5\n", "5\n").replace("line 9\n", "9\n")), 3);
    check("changes within 2·context merge into one hunk", near.hunks.length === 1, near.hunks.length);
    check("no changes: no hunks", X.diffHunks(X.lineDiff("a", "a")).hunks.length === 0);
    const atStart = X.diffHunks(X.lineDiff("b\nc", "a\nb\nc"), 3);
    check("an addition at line 1 starts at 1", atStart.hunks[0].oldStart === 1 && atStart.hunks[0].newStart === 1);
}

section("3. elideHistory — old outputs shortened in blocks, the history untouched");
{
    const obs = (n, body, extra) => `<observation step="${n}" status="ok">\n${body}\nfiles changed: +f${n}.txt\nnote: note ${n}\n</observation>` + (extra || "");
    const big = (n) => `HEAD${n}` + "x".repeat(5000) + `TAIL${n}`;
    const build = (steps) => {
        const m = [{ role: "system", content: "sys" }, { role: "user", content: "Task: t" }];
        for (let i = 1; i <= steps; i++) {
            m.push({ role: "assistant", content: i === 1 ? `Writing.\n<write_file path="data.txt">\n${"y".repeat(3000)}\n</write_file>\n<write_file path="s.txt">\nshort\n</write_file>` : "```python\nprint(1)\n```" });
            m.push({ role: "user", content: obs(i, big(i), i === 2 ? "\n\nfollow-up from the user" : "") });
        }
        return m;
    };
    for (const [steps, elided] of [[4, 0], [7, 0], [8, 4], [11, 4], [12, 8]]) {
        const out = X.elideHistory(build(steps), 4, 2000);
        const n = out.filter(m => m.content.includes("elided to save context")).length;
        check(`${steps} steps → the oldest ${elided} observations elided`, n === elided, n);
    }
    const m = build(8);
    const before = JSON.stringify(m);
    const out = X.elideHistory(m, 4, 2000);
    check("the history itself is not changed", JSON.stringify(m) === before);
    const o1 = out[3].content;
    check("an elided observation keeps its envelope, head and tail", o1.startsWith('<observation step="1" status="ok">\nHEAD1') && o1.endsWith("</observation>") && o1.includes("TAIL1"), o1.slice(0, 80));
    check("…its files-changed line and notes (in the tail)", o1.includes("files changed: +f1.txt") && o1.includes("note: note 1"));
    check("…and says which step and how much", /of step 1's output elided/.test(o1) && o1.length < 1600, o1.length);
    check("text after the envelope (a follow-up) stays", out[5].content.endsWith("follow-up from the user"));
    check("a long write_file body in an old step is elided", out[2].content.includes("lines (2.9 KB) elided") && !out[2].content.includes("y".repeat(2500)), out[2].content.slice(0, 200));
    check("…a short one stays", out[2].content.includes("<write_file path=\"s.txt\">\nshort\n</write_file>"));
    check("recent steps are sent in full", out[out.length - 1].content.includes("x".repeat(5000)));
    check("roles and count unchanged", out.length === m.length && out.every((x, i) => x.role === m[i].role));
    const smallObs = X.elideHistory([{ role: "system", content: "s" }, { role: "user", content: "t" }, ...Array.from({ length: 8 }, (_, i) => [{ role: "assistant", content: "a" }, { role: "user", content: obs(i + 1, "short output") }]).flat()], 4, 2000);
    check("short observations are never elided", !smallObs.some(x => x.content.includes("elided")));

    // v0.3.36: elide only as much as the context needs (elideToBudget).
    const m12 = build(12);
    const count = (out) => out.filter(x => x.content.includes("elided to save context")).length;
    const full = X.estimateTokens(m12, 0);
    check("budget above the whole history: nothing elided", count(X.elideToBudget(m12, 4, 2000, full + 1, 0)) === 0);
    check("…and the request is the history, unchanged", JSON.stringify(X.elideToBudget(m12, 4, 2000, full + 1, 0)) === JSON.stringify(m12));
    const four = X.estimateTokens(X.elideHistory(m12, 4, 2000, 4), 0);
    const mid = X.elideToBudget(m12, 4, 2000, four, 0);
    check("a budget that four elided steps meet: the oldest four, no more", count(mid) === 4 && mid[3].content.includes("of step 1's output elided") && mid[11].content.includes("x".repeat(5000)), count(mid));
    check("a budget nothing meets: today's elision (8 of 12)", count(X.elideToBudget(m12, 4, 2000, 10, 0)) === 8);
    check("unknown context (budget 0): today's elision", JSON.stringify(X.elideToBudget(m12, 4, 2000, 0, 0)) === JSON.stringify(X.elideHistory(m12, 4, 2000)));
    check("maxElide never elides more than the default would", count(X.elideHistory(build(8), 4, 2000, 100)) === 4);
}

section("4. Retry: what is worth retrying, and how long to wait");
{
    for (const m of ["Failed to fetch", "NetworkError when attempting to fetch resource.", "Load failed", "network error", "TypeError: Error in input stream",
        "Server Error 500: boom", "Server Error 502: Bad Gateway", "Server Error 503: Loading model", "Server Error 429: slow down", "Server Error 408: timeout",
        "The stream ended before the reply finished: the connection dropped.", "The connection closed before the server replied.",
        "The stream stalled: no data for 180 s in the middle of the reply."]) {
        check(`retry: ${m}`, X.isRetryableError(m));
    }
    for (const m of ["Server Error 400: bad", "Server Error 401: key", "Server Error 404: nope", "Server Error 501: Not Implemented",
        "Server Error 400: the request exceeds the available context size", "Unexpected token < in JSON at position 0", "weird"]) {
        check(`no retry: ${m}`, !X.isRetryableError(m));
    }
    const delays = [1, 2, 3, 4, 5, 6, 7].map(n => X.retryDelayMs(n, 2000, 30000));
    check("waits double from the first and cap", JSON.stringify(delays) === JSON.stringify([2000, 4000, 8000, 16000, 30000, 30000, 30000]), delays);
}

section("5. chatErrorHint — agent wording");
{
    const local = { apiUrl: "http://localhost:8080/v1" };
    const down = X.chatErrorHint("Failed to fetch", { ...local, retriedMs: 120000 });
    check("down after retries: how long, and that the run is paused", /retried for 2 min/.test(down) && /paused and nothing is lost/.test(down) && /server is running/.test(down), down);
    check("…not said without retries", !/paused/.test(X.chatErrorHint("Failed to fetch", local)));
    check("5xx after retries", /retried for 45 s/.test(X.chatErrorHint("Server Error 503: Loading model", { retriedMs: 45000 })));
    check("a dropped stream after retries", /kept dropping/.test(X.chatErrorHint("The stream ended before the reply finished: the connection dropped.", { ...local, retriedMs: 90000 })));
    check("overflow with auto-compaction off: Compact or turn it on", /Compact/.test(X.chatErrorHint("Server Error 400: exceeds the available context size", { autoCompact: false })));
    check("overflow even after compacting: lower max tokens", /even after compacting/.test(X.chatErrorHint("Server Error 400: exceeds the available context size", { autoCompact: true })));
}

section("6. contextGauge");
{
    const u = X.contextGauge(3200, 0, 85, 8192);
    check("unknown size: just the estimate", u.level === "unknown" && u.text === "~3.2k tok", u);
    const g = X.contextGauge(12500, 50000, 85, 8192);
    check("a quarter full: low, text with the share", g.level === "low" && g.text === "~12.5k / 50.0k · 25%" && g.frac === 0.25, g);
    check("compaction point: the reply reserve wins over 85 %", g.compactAt === 50000 - 8192, g.compactAt);
    check("the reserve is capped at half the context", X.contextGauge(1000, 16000, 85, 100000).compactAt === 8000);
    check("past the compaction point: high", X.contextGauge(45000, 50000, 85, 8192).level === "high");
    check("over 60 %: mid", X.contextGauge(31000, 50000, 85, 8192).level === "mid");
    check("auto-compaction off: no marker", X.contextGauge(1000, 50000, 0, 8192).compactAt === 0);
    check("over 100 %: the bar stays full", X.contextGauge(60000, 50000, 85, 0).frac === 1);
}

section("7. uploadWarning");
{
    const MB = 1024 * 1024;
    check("small files: no warning", X.uploadWarning([{ path: "a.csv", size: 5 * MB }], 0) === "");
    const total = X.uploadWarning([{ path: "a.bin", size: 20 * MB }, { path: "b.bin", size: 40 * MB }], 0);
    check("60 MB in total warns with the total", /60\.0 MB in 2 files/.test(total), total);
    const one = X.uploadWarning([{ path: "huge.parquet", size: 30 * MB }], 0);
    check("one 30 MB file warns by name", /huge\.parquet is 30\.0 MB/.test(one), one);
    check("many small files warn", /600 files/.test(X.uploadWarning(Array.from({ length: 600 }, (_, i) => ({ path: i + ".txt", size: 10 })), 0)));
    check("past the workspace limit: says not all will fit", /not all of it will fit/.test(X.uploadWarning([{ path: "x", size: 60 * MB }], 220 * MB)));
}

section("8. Packages and the network on Linux (v2)");
{
    const env = { kernel: "Linux 7.3.0", python: "Python 3.14", alpine: "3.24", tools: ["bash", "git", "sqlite3", "tcc", "jq", "python3"] };
    const p = X.buildSystemPrompt("", ["numpy", "pandas"], "text", 60, false, env);
    check("system prompt lists the installed packages", p.includes("Installed Python packages (besides the standard library and your own modules): numpy, pandas.\n"));
    for (const pr of ["text", "tools"]) {
        const s = X.buildSystemPrompt("", ["numpy", "pandas"], pr, 60, false, env), at = s.indexOf("Installed Python packages");
        const next = pr === "tools" ? "You act only through tool calls" : "Every reply must be exactly ONE of";
        check(`${pr}: the list is the environment's last line, after its rules`, at > s.indexOf("is interrupted (KeyboardInterrupt in Python)") && at < s.indexOf(next));
    }
    check("no packages → no list line", !X.buildSystemPrompt("").includes("Installed Python packages"));
    check("the environment names the kernel, Alpine and Python", /a real Linux system inside the user's browser tab: Linux 7\.3\.0 compiled to WebAssembly \(unkernel\), running Alpine Linux 3\.24 \(aarch64\), Python 3\.14/.test(p), p.slice(0, 400));
    check("…the programs the layer has, and not those it lacks", /Programs include bash, git, sqlite3, jq, tcc/.test(p) && !/make, /.test(p.match(/Programs include[^\n]*/)[0]));
    check("…how to compile C, because tcc is there", /tcc -run hello\.c/.test(p) && !/tcc -run/.test(X.buildSystemPrompt("", [], "text", 60, false, { tools: ["bash"] })));
    check("…and that the CPU is emulated", /The processor is emulated/.test(p));
    check("library advice only for what is installed", /pandas for tables/.test(p) && !/python-docx/.test(p) && /python-docx \(import docx\)/.test(X.buildSystemPrompt("", ["docx"])));
    check("openpyxl with pandas: read_excel works too", /openpyxl or xlsxwriter for Excel \.xlsx files \(pandas read_excel and to_excel work too\)/.test(X.buildSystemPrompt("", ["pandas", "openpyxl"])));
    check("no matplotlib: no figure-capture line", !/plt\.show\(\)/.test(p) && /plt\.show\(\) saves each open figure/.test(X.buildSystemPrompt("", ["matplotlib"])));
    // Network re-runs (off by default): PyPI only, ever.
    check("re-runs off: no network, nothing installs, the setting is named", /There is no network: pip install and every request fail/.test(p) && /"Allow network re-runs" in Settings to let a step install packages from PyPI/.test(p) && !/allowed for that step only/.test(p));
    const pn = X.buildSystemPrompt("", ["numpy"], "text", 60, true, env);
    check("re-runs on: PyPI only, per step, nothing else even then", /except PyPI for pip/.test(pn) && /network allowed for that step only/.test(pn) && /No other site can be reached, even then/.test(pn) && !/There is no network:/.test(pn));
    check("the prompt no longer says 'no pip' or warns about int32", !/no pip or micropip/.test(p) && !/int32/.test(p));

    const nf = X.networkFailureHint("pip._vendor.urllib3.exceptions.NameResolutionError: Failed to resolve 'example.com' ([Errno -2] Name does not resolve)");
    check("a host other than PyPI: only PyPI resolves", /Only PyPI can be reached/.test(nf), nf);
    const nw = X.networkFailureHint("ERROR: Could not find a version that satisfies the requirement torch (from versions: none)\nERROR: No matching distribution found for torch");
    check("no usable wheel: musllinux aarch64, no compiler", /musllinux_1_2_aarch64/.test(nw) && /building packages from source/.test(nw), nw);
    check("…and nothing for a clean run", X.networkFailureHint("Successfully installed six-1.17.0") === "" && X.networkFailureHint(undefined) === "");
    const hOff = X.moduleNotFoundHint("Traceback…\nModuleNotFoundError: No module named 'requests_oauthlib'", ["numpy"], false);
    check("unknown module, no network: nothing can be installed", /requests_oauthlib isn't installed, and nothing can be installed: there is no network/.test(hOff), hOff);
    const hOn = X.moduleNotFoundHint("ModuleNotFoundError: No module named 'humanize'", ["numpy"], true);
    check("unknown module, re-runs on: pip install in a shell step, held until allowed", /pip install NAME/.test(hOn) && /held until the user allows the network/.test(hOn), hOn);
    check("a known module (submodule typo): no hint", X.moduleNotFoundHint("ModuleNotFoundError: No module named 'numpy.foo'", ["numpy"], true) === "");
    check("pandas' missing optional dependency counts", /xlrd isn't installed/.test(X.moduleNotFoundHint("ImportError: Missing optional dependency 'xlrd'.", ["pandas"], false)));
    check("micropip: this is CPython, use pip", /There is no micropip here: this is CPython on Linux/.test(X.moduleNotFoundHint("ModuleNotFoundError: No module named 'micropip'", [], true)));
    check("no error: no hint", X.moduleNotFoundHint("all good", [], true) === "");
    // EXTRAS.md §6: a module that is the agent's own, in /workspace.
    const own = X.moduleNotFoundHint("ModuleNotFoundError: No module named 'textstats'", [], true, ["textstats/__init__.py", "textstats/tests/test_ts.py"]);
    check("a missing module that is a workspace package: run as a module, not 'pip install'", /textstats is in \/workspace \(textstats\/__init__\.py\)/.test(own) && /python3 -m unittest discover finds the tests in every package/.test(own) && !/pip install/.test(own), own);
    check("…and a single .py file too", /helper is in \/workspace \(helper\.py\)/.test(X.moduleNotFoundHint("ModuleNotFoundError: No module named 'helper'", [], false, ["helper.py"])));
}

section("9. readEntry — dropped folders, read in batches");
{
    const file = (name, text) => ({ isFile: true, file: (res) => res(new File([text], name)) });
    const dir = (name, children, batch = 2) => ({
        isDirectory: true, name,
        createReader() { let i = 0; return { readEntries: (res) => { res(children.slice(i, i + batch)); i += batch; } }; },
    });
    const tree = dir("proj", [file("a.txt", "A"), dir("src", [file("m.py", "M"), file("n.py", "N"), file("o.py", "O")]), file("b.txt", "B")]);
    const out = [];
    await X.readEntry(tree, "", out);
    check("every file, with its folder path, across batches", JSON.stringify(out.map(o => o.path)) === JSON.stringify(["proj/a.txt", "proj/src/m.py", "proj/src/n.py", "proj/src/o.py", "proj/b.txt"]), out.map(o => o.path));
    check("files are not read yet (sizes come first)", out.every(o => o.file instanceof File && !("bytes" in o)) && out[1].file.size === 1);
}

section("10. Export: the retry note survives");
{
    const s = X.validateSession({ task: "t", messages: [], timeline: [{ type: "step", n: 1, kind: "code", retryNote: "🔌 The endpoint answered again after 2 retries (about 6 s without a reply)." }] });
    check("validateSession keeps retryNote", s.timeline[0].retryNote.includes("answered again"));
    check("the transcript shows it", X.transcriptMarkdown(s).includes("> 🔌 The endpoint answered again"));
}


section("11. Local network requests from an https page");
{
    // Both read the page's scheme from `location`, and endpointFetch calls `fetch`: stub them.
    const realFetch = globalThis.fetch;
    let seen;
    globalThis.fetch = (url, init) => { seen = init; return Promise.resolve(url); };
    const on = (protocol, url, init) => { globalThis.location = { protocol }; seen = undefined; X.endpointFetch(url, init); return seen; };
    const init = { method: "POST", headers: { a: "1" } };
    check("an https page calling a plain-http LAN name asks Chrome for local network access",
        on("https:", "http://pc.fritz.box:8080/v1/chat/completions", init).targetAddressSpace === "local");
    check("…and keeps the request's own options", on("https:", "http://192.168.1.20:8080/v1/models", init).headers.a === "1");
    check("…without changing the caller's object", !("targetAddressSpace" in init));
    check("loopback needs no permission", on("https:", "http://localhost:8080/v1/models", init) === init);
    check("an https endpoint is left alone", on("https:", "https://api.openai.com/v1/models", init) === init);
    check("an http or file page is left alone", on("http:", "http://192.168.1.20:8080/v1/models", init) === init
        && on("file:", "http://192.168.1.20:8080/v1/models", init) === init);
    const hint = X.chatErrorHint("Failed to fetch", { apiUrl: "http://192.168.1.20:8080/v1", mixedContent: true });
    check("the mixed-content hint names Chrome's prompt and the ways around it",
        /local network access/.test(hint) && /over http/.test(hint) && !/CORS/.test(hint), hint);
    globalThis.fetch = realFetch;
    delete globalThis.location;
}

report();
