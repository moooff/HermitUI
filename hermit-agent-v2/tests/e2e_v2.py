"""End-to-end test of HermitUI Agent v2: the built single file, opened from file:// in
headless Chromium, against the scripted mock endpoint (mock_openai.py, copied from v1).
Covers what v2 adds: Linux boots in the tab, run_shell and ```bash steps, a C program
compiled and run with tcc, subprocesses and threads, timeouts that interrupt and keep the
variables, a step that ignores the interrupt, the workspace as the guest sees it, the
network (none, or PyPI only for an allowed step), and export -> import with shell steps.

    python3 build.py && ../benchmark/.venv/bin/python tests/e2e_v2.py [--app dist/x.html] [--pypi]

--pypi also installs a package from the real PyPI in an allowed step (needs internet).
E2E_ONLY=boot,native,... runs named scenarios. Timings go to tests/results/e2e_v2-*.json.
The page's CSP blocks eval(), so waits poll page.evaluate() instead of wait_for_function.
"""
import json
import os
import pathlib
import sys
import tempfile
import time
import zipfile

from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(line_buffering=True)
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from mock_openai import serve  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parent.parent
APP = pathlib.Path(sys.argv[sys.argv.index("--app") + 1]).resolve() if "--app" in sys.argv else ROOT / "dist" / "hermit-agent-v2.html"
PYPI = "--pypi" in sys.argv
DATA_CSV = b"region,amount\nnorth,120.5\nsouth,80\nnorth,99.5\n"
FAILS = []
TIMINGS = {}
HELLO_C = '#include <stdio.h>\n#include <math.h>\nint main(void) {\n    printf("hello from C, sqrt(2)=%.4f\\n", sqrt(2.0));\n    return 0;\n}\n'


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("" if cond or not detail else f"\n        {str(detail)[:1500]}"))
    if not cond:
        FAILS.append(name)


def calls(*cs, content=""):
    return {"content": content, "tool_calls": [{"name": c[0], "arguments": c[1]} for c in cs]}


def text(content):
    return {"content": content}


def scripts():
    return {
        # Native tool calls: the showcase path.
        "E2E-LINUX": [
            calls(("run_shell", {"command": "uname -sr; cat /etc/alpine-release; python3 --version; id -un; pwd; wc -l data.csv"}), content="Looking around."),
            calls(("write_file", {"path": "hello.c", "content": HELLO_C})),
            calls(("run_shell", {"command": "tcc -run hello.c -lm && tcc -o hello hello.c -lm && ./hello && file_type=$(head -c 4 hello | od -An -c | tr -d ' ') && echo \"built: $file_type\""})),
            calls(("run_python", {"code": (
                "import subprocess, threading, os\n"
                "out = subprocess.run(['sh', '-c', 'echo from a child process; ls'], capture_output=True, text=True).stdout\n"
                "hits = []\n"
                "ts = [threading.Thread(target=hits.append, args=(i,)) for i in range(4)]\n"
                "[t.start() for t in ts]; [t.join() for t in ts]\n"
                "os.makedirs('out', exist_ok=True)\n"
                "open('out/report.txt', 'w').write(out + f'threads={sorted(hits)}\\n')\n"
                "print(out.strip()); print('threads', sorted(hits))\n")})),
            calls(("run_shell", {"command": "sqlite3 :memory: 'select 6*7;' && jq -n '{ok: true}' && echo 'printf(\"lua %d\\\\n\", 2^10)' > /tmp/x.lua; lua5.4 -e 'print(\"lua \" .. 2^10)'"})),
            calls(("run_shell", {"command": "exit 3"})),
            calls(("finish", {"answer": "Done: compiled `hello.c` and wrote `out/report.txt`."})),
        ],
        # The text protocol: a ```bash fence is a shell step.
        "E2E-BASHFENCE": [
            text("List it.\n```bash\necho shell-ran; ls -1\n```"),
            text("Done."),
        ],
        # Timeouts: SIGINT keeps the variables; a step that ignores it loses the process.
        "E2E-TIMEOUT": [
            calls(("run_python", {"code": "kept = 41\nprint('set')"})),
            calls(("run_python", {"code": "import time\nwhile True:\n    time.sleep(0.05)"})),
            calls(("run_python", {"code": "print('kept is', kept + 1)"})),
            calls(("run_python", {"code": "import signal, time\nsignal.signal(signal.SIGINT, signal.SIG_IGN)\nwhile True:\n    time.sleep(0.05)"})),
            calls(("run_python", {"code": "print('alive', 'kept' in globals())"})),
            # A shell step on the time limit stops with everything it started; earlier steps' processes live on.
            calls(("run_shell", {"command": "nohup sleep 1000 > /dev/null 2>&1 & echo $! > /tmp/keep.pid; echo keep-started"})),
            calls(("run_shell", {"command": "sleep 2000 & echo $! > /tmp/bg.pid; echo before-the-hang; sleep 900 | tail -5"})),
            calls(("run_shell", {"command": "kill -0 $(cat /tmp/keep.pid) && echo keep-alive; kill -0 $(cat /tmp/bg.pid) 2>/dev/null && echo bg-alive || echo bg-gone; echo hung=$(ps -o args | awk '$1 == \"sleep\" && $2 == \"900\"' | wc -l)"})),
            calls(("finish", {"answer": "Done."})),
        ],
        # Effects: a shell step that deletes the user's file is held; reject rolls it back.
        "E2E-SHELLRISK": [
            calls(("run_shell", {"command": "rm data.csv && echo removed"})),
            calls(("run_shell", {"command": "ls; test -f data.csv && echo still-there"})),
            calls(("finish", {"answer": "Kept it."})),
        ],
        # The network: nothing but PyPI, and PyPI only when the step is allowed.
        "E2E-NET": [
            calls(("run_shell", {"command": "python3 -c \"import urllib.request; urllib.request.urlopen('http://example.com', timeout=5)\" 2>&1 | tail -1; pip install --quiet --only-binary=:all: humanize 2>&1 | tail -2"})),
            calls(("run_python", {"code": "import humanize; print('humanize', humanize.naturalsize(123456789))"})),
            calls(("finish", {"answer": "Done."})),
        ],
        # The scientific build: pandas and a captured matplotlib figure.
        "E2E-SCI": [
            calls(("run_python", {"code": (
                "import time\nt0 = time.time()\nimport pandas as pd\nimport matplotlib.pyplot as plt\n"
                "df = pd.read_csv('data.csv')\ns = df.groupby('region')['amount'].sum()\nprint(s.to_dict())\n"
                "s.plot.bar(); plt.title('amount by region'); plt.show()\nprint('imports+plot %.1f s' % (time.time() - t0))\n")})),
            calls(("run_python", {"code": "import seaborn, numpy as np\nprint('seaborn', seaborn.__version__, int(np.arange(10**6, dtype=np.int64).sum()))"})),
            calls(("finish", {"answer": "Done."})),
        ],
        # After the user worked in the terminal: the agent sees the file, and the step's
        # changes don't include it.
        "E2E-AFTERTERM": [
            calls(("run_shell", {"command": "cat t.txt; echo agent > a.txt"})),
            calls(("finish", {"answer": "Done."})),
        ],
        # EXTRAS.md §6: a test script in a subfolder imports the workspace's package.
        "E2E-PYPATH": [
            calls(("run_shell", {"command": "mkdir -p pkg/tests && echo 'def f(): return 42' > pkg/__init__.py && printf 'from pkg import f\\nprint(\"pkg says\", f())\\n' > pkg/tests/t.py && python3 pkg/tests/t.py"})),
            calls(("finish", {"answer": "Done."})),
        ],
        "E2E-EXPORT": [
            calls(("run_shell", {"command": "echo exported > note.txt; cat note.txt"})),
            calls(("finish", {"answer": "Done."})),
            calls(("finish", {"answer": "After import."})),
        ],
    }


def wait_until(page, js, timeout=60, what=""):
    end = time.time() + timeout
    while time.time() < end:
        last = page.evaluate(js)
        if last:
            return last
        time.sleep(0.2)
    state = page.evaluate("""() => JSON.stringify({ status: S.status, steps: S.stepCount, interp: PY.state, stage: PY.bootStage,
        last: S.timeline.slice(-2).map(t => ({ type: t.type, kind: t.kind, phase: t.phase, status: t.status, text: t.text, output: (t.output || '').slice(-400), notes: t.notes })) })""")
    raise AssertionError(f"timed out after {timeout}s waiting for {what or js}\n        app state: {state}")


def on_pageerror(e):
    FAILS.append("pageerror: " + str(e))
    print("  [pageerror]", e)


def open_app(browser):
    ctx = browser.new_context(accept_downloads=True)
    page = ctx.new_page()
    page.on("pageerror", on_pageerror)
    t0 = time.time()
    page.goto(APP.as_uri())
    # Linux boots when the page loads (init), like v1's interpreter.
    wait_until(page, "() => PY.state === 'idle' || PY.state === 'failed'", 180, "Linux boot")
    TIMINGS.setdefault("page_to_idle_s", []).append(round(time.time() - t0, 2))
    return page


def configure(page, port, timeout_s, tools=True, network=False):
    page.click("#settingsBtn")
    page.fill("#settingUrl", f"http://127.0.0.1:{port}/{'tools/' if tools else ''}v1")
    page.fill("#settingModelInput", "mock-model")
    page.fill("#settingTimeout", str(timeout_s))
    page.select_option("#settingToolMode", "native" if tools else "text")
    if network:
        page.check("#settingNetworkRerun")
    page.click("#settingSave")
    if network:
        page.wait_for_selector("#confirmModal.active", timeout=5000)
        page.click("#confirmOk")
        wait_until(page, "() => SETTINGS.networkRerun === true", 5, "network re-runs on")


def upload_csv(page):
    page.set_input_files("#wsFileInput", files=[{"name": "data.csv", "mimeType": "text/csv", "buffer": DATA_CSV}])
    wait_until(page, "() => WS.files.has('data.csv')", 10, "upload")


def start(page, task):
    page.fill("#taskInput", task)
    page.click("#sendBtn")


def steps(page):
    return page.evaluate("""() => S.timeline.filter(t => t.type === 'step').map(t => ({
        n: t.n, kind: t.kind, lang: t.lang || '', status: t.status, decision: t.decision, output: t.output || '',
        notes: t.notes || [], netAttempts: t.netAttempts || [], code: t.proposedCode || '' }))""")


def workspace(page):
    return page.evaluate("() => Object.fromEntries([...WS.files].map(([p, f]) => [p, f.origin]))")


def boot_scenario(browser, port, state):
    print("— boot: Linux in the tab, the panel, the status bar")
    page = open_app(browser)
    info = page.evaluate("() => PY.info")
    check("Linux booted", page.evaluate("() => PY.state") == "idle", page.evaluate("() => PY.state"))
    check("the kernel is Linux, the machine aarch64", info and info["kernel"].startswith("Linux ") and info["machine"] == "aarch64", info and {k: info[k] for k in ("kernel", "machine", "pyVersion")})
    check("Python 3.14 runs in it", info and info["pyVersion"].startswith("3.14"), info and info["pyVersion"])
    check("boot timings add up", info and info["bootMs"] > 0 and info["kernelMs"] > 0 and info["inflateMs"] + info["kernelMs"] + info["setupMs"] + info["pythonMs"] <= info["bootMs"] + 5, info and {k: info[k] for k in ("bootMs", "inflateMs", "kernelMs", "setupMs", "pythonMs")})
    check("the kernel's console was captured", info and len(info["console"]) > 5, info and info["console"][:5])
    TIMINGS["boot"] = {k: info[k] for k in ("bootMs", "inflateMs", "kernelMs", "setupMs", "pythonMs")} if info else {}
    check("the status bar says Linux is idle", page.inner_text("#statInterp").startswith("🐧 Linux idle"), page.inner_text("#statInterp"))
    page.click("#linuxBadge")
    wait_until(page, "() => document.getElementById('linuxModal').classList.contains('active')", 5, "Linux panel")
    body = page.inner_text("#linuxBody")
    check("the panel shows the kernel, the boot bar and the console", "Kernel" in body and "Boot:" in body and "Kernel console" in body and "Programs" in body, body[:600])
    page.click("#linuxClose")
    page.context.close()


def native_scenario(browser, port, state):
    print("— native: run_shell, tcc, subprocess and threads, more tools, an exit status, finish")
    page = open_app(browser)
    configure(page, port, 60)
    upload_csv(page)
    n0 = len(state.requests)
    t0 = time.time()
    start(page, "E2E-LINUX: show what this Linux can do")
    wait_until(page, "() => S.status === 'done'", 240, "finish")
    TIMINGS["native_task_s"] = round(time.time() - t0, 1)
    st = steps(page)
    check("steps: shell, write, shell, python, shell, shell (fails), finish",
          [(s["kind"], s["lang"]) for s in st] == [("code", "sh"), ("files", ""), ("code", "sh"), ("code", ""), ("code", "sh"), ("code", "sh"), ("final", "")], [(s["kind"], s["lang"], s["status"]) for s in st])
    o1 = st[0]["output"]
    check("uname says Linux, Alpine 3.24, Python 3.14, user 'user' in /workspace", "Linux" in o1 and "3.24" in o1 and "Python 3.14" in o1 and "\nuser\n" in o1 and "/workspace" in o1, o1)
    check("…and the shell sees the uploaded file (4 lines)", "4 data.csv" in o1, o1)
    o3 = st[2]["output"]
    check("tcc compiled and ran C, in both modes", o3.count("hello from C, sqrt(2)=1.4142") == 2 and "built: 177ELF" in o3.replace("\\", ""), o3)
    check("…and the built program is a new workspace file", "hello" in workspace(page), list(workspace(page)))
    o4 = st[3]["output"]
    check("subprocess and threads work in Python", "from a child process" in o4 and "threads [0, 1, 2, 3]" in o4, o4)
    o5 = st[4]["output"]
    check("sqlite3, jq and lua run", "42" in o5 and '"ok": true' in o5 and "lua 1024" in o5, o5)
    check("a failing command is an error with its exit status", st[5]["status"] == "error" and "exited with status 3" in st[5]["output"], st[5])
    reqs = state.requests[n0:]
    check("the system prompt offers run_shell and names the kernel", "run_shell" in reqs[0]["messages"][0]["content"] and "compiled to WebAssembly (unkernel)" in reqs[0]["messages"][0]["content"])
    check("the shell tool's result goes back as a tool message", reqs[1]["messages"][-1]["role"] == "tool" and "Linux" in reqs[1]["messages"][-1]["content"])
    ws = workspace(page)
    check("committed: hello.c, hello, out/report.txt (agent), data.csv (user)", ws.get("hello.c") == "agent" and ws.get("out/report.txt") == "agent" and ws.get("data.csv") == "user", ws)
    card = page.locator(".step-card").nth(0).inner_text()
    check("the shell step's card shows the command", "uname -sr" in card, card[:300])
    page.context.close()


def bashfence_scenario(browser, port, state):
    print("— text protocol: a ```bash block runs as a shell step")
    page = open_app(browser)
    configure(page, port, 30, tools=False)
    upload_csv(page)
    start(page, "E2E-BASHFENCE: list the files")
    wait_until(page, "() => S.status === 'done'", 90, "done")
    st = steps(page)
    check("the fence ran in the shell", st[0]["lang"] == "sh" and "shell-ran" in st[0]["output"] and "data.csv" in st[0]["output"], st[0])
    page.context.close()


def timeout_scenario(browser, port, state):
    print("— timeouts: SIGINT keeps the variables; a step that ignores it is killed; a shell step stops with its processes")
    page = open_app(browser)
    configure(page, port, 3)
    t0 = time.time()
    start(page, "E2E-TIMEOUT: loop forever")
    wait_until(page, "() => S.status === 'done'", 120, "done")
    TIMINGS["timeout_task_s"] = round(time.time() - t0, 1)
    st = steps(page)
    check("the endless loop was interrupted: KeyboardInterrupt, with a note", st[1]["status"] == "error" and "KeyboardInterrupt" in st[1]["output"] and any("interrupted (SIGINT" in n for n in st[1]["notes"]), st[1])
    check("…and the variables survived it", "kept is 42" in st[2]["output"], st[2]["output"])
    check("a step that ignores SIGINT: its process is killed after the grace time", st[3]["status"] == "error" and "didn't stop on SIGINT" in st[3]["output"], st[3]["output"])
    check("…the next step runs in a fresh Python, and is told so", "alive False" in st[4]["output"] and any("A new Python process was started" in n for n in st[4]["notes"]), st[4])
    check("…and Linux itself was not restarted", page.evaluate("() => PY.gen") == 1, page.evaluate("() => PY.gen"))
    check("a shell step on the time limit: output kept, a plain message, a note", st[6]["status"] == "error" and "before-the-hang" in st[6]["output"]
          and "stopped, together with every process it started" in st[6]["output"] and "KeyboardInterrupt" not in st[6]["output"]
          and any("time limit was reached" in n for n in st[6]["notes"]), st[6])
    check("…its pipe and background process are gone; an earlier step's server lives on",
          "keep-alive" in st[7]["output"] and "bg-gone" in st[7]["output"] and "hung=0" in st[7]["output"], st[7]["output"])
    page.context.close()


def shellrisk_scenario(browser, port, state):
    print("— effects: a shell rm of the user's file is held; reject rolls it back")
    page = open_app(browser)
    configure(page, port, 30)
    upload_csv(page)
    start(page, "E2E-SHELLRISK: clean up")
    wait_until(page, "() => S.status === 'awaiting-approval'", 90, "held rm")
    card = page.locator(".step-card.phase-pending-approval")
    check("rm data.csv in the shell is held", "deletes your file data.csv" in card.inner_text(), card.inner_text()[:400])
    card.locator("[data-action=reject]").click()
    wait_until(page, "() => S.status === 'done'", 90, "done")
    st = steps(page)
    check("rejected and rolled back: the next shell step sees the file", st[0]["status"] == "rejected" and "still-there" in st[1]["output"], [st[0]["status"], st[1]["output"]])
    page.context.close()


def net_scenario(browser, port, state):
    print("— network: no host resolves, PyPI is held until allowed" + (" (and installs from the real PyPI)" if PYPI else ""))
    page = open_app(browser)
    configure(page, port, 120, network=True)
    start(page, "E2E-NET: install humanize")
    wait_until(page, "() => S.status === 'awaiting-approval'", 120, "held pip")
    card = page.locator(".step-card.phase-pending-approval")
    st = steps(page)
    check("example.com doesn't resolve", "Name does not resolve" in st[0]["output"] or "Temporary failure" in st[0]["output"] or "Name or service not known" in st[0]["output"], st[0]["output"][-600:])
    check("pip's request to PyPI was recorded and holds the step", any(a.startswith("PyPI https://pypi.org/simple/humanize") for a in st[0]["netAttempts"]) and card.locator("[data-action=rerun-net]").count() == 1, st[0]["netAttempts"])
    if not PYPI:
        card.locator("[data-action=approve]").click()
        wait_until(page, "() => S.status === 'done'", 120, "done")
        check("without the install, import humanize fails", "ModuleNotFoundError" in steps(page)[1]["output"], steps(page)[1]["output"][-300:])
        page.context.close()
        return
    t0 = time.time()
    card.locator("[data-action=rerun-net]").click()
    wait_until(page, "() => S.status === 'done'", 240, "done")
    TIMINGS["pip_humanize_s"] = round(time.time() - t0, 1)
    st = steps(page)
    check("with network allowed, pip installed humanize from PyPI", "humanize 123.5 MB" in st[1]["output"] and st[1]["status"] == "ok", st[0]["output"][-600:] + "\n---\n" + st[1]["output"][-300:])
    page.context.close()


def export_scenario(browser, port, state):
    print("— export → import keeps the shell steps")
    page = open_app(browser)
    configure(page, port, 30)
    start(page, "E2E-EXPORT: write a note")
    wait_until(page, "() => S.status === 'done'", 90, "done")
    with page.expect_download() as dl:
        page.click("#exportBtn")
        page.click("#exportSessionBtn")
    zpath = str(pathlib.Path(tempfile.mkdtemp()) / "v2-session.zip")
    dl.value.save_as(zpath)
    z = zipfile.ZipFile(zpath)
    check("the transcript shows the command as bash", "```bash\necho exported" in z.read("transcript.md").decode())
    check("the workspace file is in the export", z.read("workspace/note.txt") == b"exported\n")
    page.context.close()
    page = open_app(browser)
    page.set_input_files("#importInput", zpath)
    wait_until(page, "() => S.status === 'paused' && S.timeline.length > 0", 30, "import")
    check("the imported shell step keeps its language", steps(page)[0]["lang"] == "sh")
    configure(page, port, 30)
    start(page, "after import")
    wait_until(page, "() => S.status === 'done' && S.stepCount === 3", 90, "follow-up")
    wait_until(page, "() => PY.state === 'idle'", 60, "Linux after import")
    out = page.evaluate("() => [PY.state, S.timeline.filter(t => t.type === 'step').map(t => t.kind + ':' + (t.status || ''))]")
    check("…and the session goes on in a fresh Linux", out[0] == "idle" and out[1][-1] == "final:", out)
    page.context.close()


def sci_scenario(browser, port, state):
    print("— sci build: pandas, a captured matplotlib figure, seaborn")
    page = open_app(browser)
    if page.evaluate("() => LINUX.build") == "sci":
        wait_until(page, "() => !PY.warming", 120, "warm-up")
    if page.evaluate("() => LINUX.build") != "sci":
        print("  (skipped: not the sci build)")
        page.context.close()
        return
    configure(page, port, 120)
    upload_csv(page)
    t0 = time.time()
    start(page, "E2E-SCI: chart it")
    wait_until(page, "() => S.status === 'done'", 300, "done")
    TIMINGS["sci_task_s"] = round(time.time() - t0, 1)
    st = steps(page)
    check("pandas summed the CSV", "{'north': 220.0, 'south': 80.0}" in st[0]["output"], st[0]["output"][-800:])
    figs = page.evaluate("() => S.timeline.filter(t => t.type === 'step')[0].figures || []")
    check("plt.show() saved the figure as figures/step-1-1.png", [f["path"] for f in figs] == ["figures/step-1-1.png"] and "figures/step-1-1.png" in workspace(page), figs)
    check("the scientific stack was warmed up after boot", page.evaluate("() => DEBUG.entries.some(e => /warmed up: numpy, pandas, matplotlib.pyplot/.test(e.text))"))
    check("seaborn imports, numpy sums in 64 bit", "seaborn 0.13" in st[1]["output"] and "499999500000" in st[1]["output"], st[1]["output"][-500:])
    print("        " + " ".join(l for l in st[0]["output"].splitlines() if l.startswith("imports+plot")))
    page.context.close()


TERM_TEXT = """() => { const b = TERM.xterm.buffer.active; const out = [];
    for (let i = 0; i < b.length; i++) out.push(b.getLine(i).translateToString(true)); return out.join("\\n"); }"""


def term_type(page, text):
    page.keyboard.type(text)
    page.keyboard.press("Enter")


def terminal_scenario(browser, port, state):
    print("— terminal: bash on a pty, Ctrl-C, the Python REPL, files become the user's, then a step")
    page = open_app(browser)
    configure(page, port, 30)
    page.click("#terminalBtn")
    wait_until(page, "() => TERM.connected", 60, "shell")
    wait_until(page, f"() => ({TERM_TEXT})().includes('user@linux-in-a-tab:/workspace$')", 30, "prompt")
    check("the drawer shows a bash prompt in /workspace", True)
    term_type(page, "echo hello-from-shell > t.txt; uname -sr; tty")
    wait_until(page, f"() => ({TERM_TEXT})().includes('/dev/pts/')", 30, "uname and tty")
    txt = page.evaluate(TERM_TEXT)
    check("commands run on a real pty", "Linux 7." in txt and "/dev/pts/" in txt, txt[-400:])
    wait_until(page, "() => WS.files.has('t.txt')", 15, "t.txt pulled")
    check("a file written in the shell lands in the workspace as the user's", page.evaluate("() => WS.files.get('t.txt').origin") == "user")
    term_type(page, "sleep 60")
    time.sleep(1.0)
    page.keyboard.press("Control+C")
    term_type(page, "echo after-ctrl-c")
    wait_until(page, f"() => ({TERM_TEXT})().includes('after-ctrl-c\\n')", 20, "Ctrl-C")
    check("Ctrl-C interrupts the foreground program", True)
    term_type(page, "python3 -q")
    wait_until(page, f"() => ({TERM_TEXT})().includes('>>> ')", 30, "python REPL")
    term_type(page, "6 * 7")
    wait_until(page, f"() => ({TERM_TEXT})().split('\\n').some(l => l.trim() === '42')", 20, "REPL answer")
    page.keyboard.press("Control+D")
    check("the Python REPL works interactively", True)
    term_type(page, "rm t.txt; echo x > keep.txt")
    wait_until(page, "() => !WS.files.has('t.txt') && WS.files.has('keep.txt')", 15, "delete pulled")
    check("a deletion in the shell is pulled too", True)
    term_type(page, "echo hello-again > t.txt")
    wait_until(page, "() => WS.files.has('t.txt')", 15, "t.txt again")
    start(page, "E2E-AFTERTERM: read it")
    wait_until(page, "() => S.status === 'done'", 60, "done")
    st = steps(page)
    ch = page.evaluate("() => S.timeline.filter(t => t.type === 'step')[0].changes")
    check("the agent's step sees the shell's file", "hello-again" in st[0]["output"], st[0]["output"])
    check("…and its changes are only its own", ch and [c["path"] for c in ch.get("added", [])] == ["a.txt"] and not ch.get("modified") and not ch.get("deleted"), ch)
    page.click("#killBtn")
    wait_until(page, f"() => ({TERM_TEXT})().includes('Linux is restarting')", 20, "restart note")
    wait_until(page, "() => TERM.connected && PY.state === 'idle'", 60, "reconnect")
    check("after Kill, the open terminal gets a new shell by itself", True)
    page.context.close()


def extras_scenario(browser, port, state):
    print("— extras (EXTRAS.md): demo chips, run a workspace file, open a step in the terminal, live numbers")
    page = open_app(browser)
    configure(page, port, 30)
    chips = page.locator(".demo-chip")
    check("the empty state offers demo tasks", chips.count() == 4, chips.count())
    chips.nth(2).click()
    wait_until(page, "() => WS.files.has('sales.csv')", 10, "demo file")
    check("the SQLite demo fills the task box and adds sales.csv as yours",
          "sqlite3" in page.input_value("#taskInput") and page.evaluate("() => WS.files.get('sales.csv').origin") == "user")
    page.fill("#taskInput", "")
    page.set_input_files("#wsFileInput", files=[{"name": "hello.sh", "mimeType": "text/plain", "buffer": b"echo ran-from-the-workspace $((6*7))\n"}])
    wait_until(page, "() => WS.files.has('hello.sh')", 10, "upload")
    check("a .sh file gets a run button, a .csv file none", page.locator('[data-action=run-file][data-path="hello.sh"]').count() == 1 and page.locator('[data-action=run-file][data-path="sales.csv"]').count() == 0)
    page.locator('[data-action=run-file][data-path="hello.sh"]').click()
    wait_until(page, f"() => ({TERM_TEXT})().includes('ran-from-the-workspace 42')", 60, "run in terminal")
    check("▶ runs the file in the terminal", True)
    page.click("#terminalClose")
    start(page, "E2E-AFTERTERM: read it")
    wait_until(page, "() => S.status === 'done'", 60, "done")
    btn = page.locator(".step-card [data-action=to-terminal]")
    check("a shell step's card offers 'Open in terminal'", btn.count() == 1, btn.count())
    btn.first.click()
    wait_until(page, f"() => ({TERM_TEXT})().includes('$ cat t.txt; echo agent > a.txt')", 30, "pasted command")
    time.sleep(0.8)
    check("…which puts the command at the prompt without running it", "No such file" not in page.evaluate(TERM_TEXT).split("cat t.txt; echo agent > a.txt")[-1])
    page.click("#terminalClose")
    page.click("#linuxBadge")
    wait_until(page, "() => (document.getElementById('linuxLive') || {}).textContent?.includes('blocks of ARM code')", 15, "live numbers")
    t1 = page.inner_text("#linuxLive")
    time.sleep(2.2)
    t2 = page.inner_text("#linuxLive")
    check("the Linux panel shows live numbers that update", "Memory in use" in t1 and "Processes" in t1 and t1 != t2, t1[:300])
    page.click("#linuxClose")
    page.fill("#taskInput", "")
    page.click("#newSessionBtn")
    if page.is_visible("#confirmModal.active"):
        page.click("#confirmOk")
    wait_until(page, "() => !S.task", 10, "new session")
    start(page, "E2E-PYPATH: a package with tests")
    wait_until(page, "() => S.status === 'done'", 60, "done")
    check("a script in a subfolder imports the workspace's package (PYTHONPATH)", "pkg says 42" in steps(page)[0]["output"], steps(page)[0]["output"][-300:])
    page.context.close()


SCENARIOS = [("boot", boot_scenario), ("native", native_scenario), ("bashfence", bashfence_scenario), ("timeout", timeout_scenario),
             ("shellrisk", shellrisk_scenario), ("net", net_scenario), ("export", export_scenario), ("terminal", terminal_scenario), ("extras", extras_scenario), ("sci", sci_scenario)]


def main():
    if not APP.exists():
        sys.exit(f"{APP} not found: run python3 build.py first")
    only = [x for x in os.environ.get("E2E_ONLY", "").split(",") if x]
    server, port, state = serve({})
    state.scripts.update(scripts())
    print(f"== chromium, {APP.name} ({APP.stat().st_size / 1e6:.1f} MB), mock on :{port}")
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        try:
            for name, fn in SCENARIOS:
                if only and name not in only:
                    continue
                try:
                    fn(browser, port, state)
                except AssertionError as e:
                    check(f"{name}: scenario completed", False, str(e))
        finally:
            browser.close()
            server.shutdown()
    out = ROOT / "tests" / "results"
    out.mkdir(parents=True, exist_ok=True)
    (out / f"e2e_v2-{time.strftime('%Y%m%d-%H%M%S')}.json").write_text(json.dumps({"app": APP.name, "timings": TIMINGS, "fails": FAILS}, indent=1))
    print(f"timings: {json.dumps(TIMINGS)}")
    print(f"\n{'FAILED: ' + ', '.join(FAILS) if FAILS else 'all checks passed'}")
    sys.exit(1 if FAILS else 0)


if __name__ == "__main__":
    main()
