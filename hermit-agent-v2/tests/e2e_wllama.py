"""End-to-end test of the in-tab model build (dist/hermit-agent-v2-wllama.html, DESIGN.md §11):
a real GGUF loaded through Settings' file picker runs the agent in the same tab as Linux,
with no endpoint at all.

    python3 build.py --only wllama
    ../benchmark/.venv/bin/python -W ignore tests/e2e_wllama.py [--gguf PATH] [--ctx 8192]
        [--effort off] [--task shell,python] [--serve] [--gpu] [--headed]

Checks: the core build carries none of it; the engine loads the GGUF (CPU, one thread:
headless Chromium on file:// has neither WebGPU nor cross-origin isolation); the header
and the context size come from the loaded model; the tool protocol follows the model's
chat template; each task runs on Autopilot and its result is checked in the workspace or
the step output; once the first task starts the tab's connections are locked to no host
at all (connect-src blob: data:), and a fetch to the internet fails. Timings (load,
per-step speed and prompt size) are printed and written to tests/results/e2e_wllama-*.json.
Default model: ../benchmark/models/Qwen3-1.7B-Q4_K_M.gguf (benchmark/download_models.py).
"""
import json
import pathlib
import socket
import subprocess
import sys
import time
import urllib.request

from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(line_buffering=True)
ROOT = pathlib.Path(__file__).resolve().parent.parent


def arg(name, default):
    return sys.argv[sys.argv.index(name) + 1] if name in sys.argv else default


APP = ROOT / "dist" / "hermit-agent-v2-wllama.html"
CORE = ROOT / "dist" / "hermit-agent-v2.html"
GGUF = pathlib.Path(arg("--gguf", str(ROOT.parent / "benchmark" / "models" / "Qwen3-1.7B-Q4_K_M.gguf"))).resolve()
CTX = int(arg("--ctx", "8192"))
EFFORT = arg("--effort", "off")
GPU = "--gpu" in sys.argv
# --serve: the page and the model from ../benchmark/serve.py (http, COOP/COEP, so wllama
# gets threads), the model through the URL field (the download path). --gpu implies it:
# Windows Edge over CDP (the benchmark's launcher), the only real WebGPU from WSL.
SERVE = "--serve" in sys.argv or GPU
PORT = 8471
EDGE_EXE = "/mnt/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"
EDGE_CDP_PORT = 9223
FAILS = []
RESULT = {"model": GGUF.name, "ctx": CTX, "effort": EFFORT, "tasks": []}

TASKS = {
    "shell": {
        "task": "Run the shell command `uname -m` and tell me the machine name it prints.",
        "check": lambda page, out: "aarch64" in out,
    },
    "python": {
        "task": "Use Python to compute 2**100 and write the number into a file result.txt.",
        "check": lambda page, out: "1267650600228229401496703205376" in (file_text(page, "result.txt") or ""),
    },
}


def check(name, cond, detail=""):
    print(("  PASS  " if cond else "  FAIL  ") + name + ("" if cond or not detail else f"\n        {str(detail)[:1500]}"))
    if not cond:
        FAILS.append(name)


def file_text(page, path):
    return page.evaluate("(p) => { const f = WS.files.get(p); return f ? new TextDecoder().decode(WS.blobs.get(f.hash)) : null; }", path)


def wait_until(page, js, timeout, what, every=0.5, progress=None):
    end = time.time() + timeout
    last = None
    while time.time() < end:
        v = page.evaluate(js)
        if v:
            return v
        if progress:
            p = page.evaluate(progress)
            if p != last:
                print("    " + str(p))
                last = p
        time.sleep(every)
    raise AssertionError(f"timed out after {timeout}s waiting for {what}")


def port_open(port):
    with socket.socket() as so:
        so.settimeout(0.5)
        return so.connect_ex(("127.0.0.1", port)) == 0


def ensure_server():
    if port_open(PORT):
        return None
    proc = subprocess.Popen([sys.executable, str(ROOT.parent / "benchmark" / "serve.py"), "--port", str(PORT)],
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(50):
        if port_open(PORT):
            return proc
        time.sleep(0.2)
    sys.exit("serve.py didn't start")


def launch_edge():
    win_temp = subprocess.run(["cmd.exe", "/c", "echo %TEMP%"], capture_output=True, text=True, cwd="/mnt/c").stdout.strip()
    proc = subprocess.Popen([EDGE_EXE, "--headless=new", f"--remote-debugging-port={EDGE_CDP_PORT}", "--enable-unsafe-webgpu",
                             "--enable-features=WebGPU", f"--user-data-dir={win_temp}\\hermit-v2-wllama-edge", "--no-first-run"],
                            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(100):
        try:
            urllib.request.urlopen(f"http://127.0.0.1:{EDGE_CDP_PORT}/json/version", timeout=1)
            return proc
        except OSError:
            time.sleep(0.3)
    proc.terminate()
    sys.exit("Edge's CDP endpoint never came up")


def rel_url(path):
    return f"http://127.0.0.1:{PORT}/" + pathlib.Path(path).resolve().relative_to(ROOT.parent).as_posix()


def main():
    if not GGUF.exists():
        sys.exit(f"No model at {GGUF}: pass --gguf PATH (benchmark/download_models.py fetches the ladder).")
    names = arg("--task", ",".join(TASKS)).split(",")
    errors = []
    server = ensure_server() if SERVE else None
    edge = launch_edge() if GPU else None
    try:
        with sync_playwright() as pw:
            browser = pw.chromium.connect_over_cdp(f"http://127.0.0.1:{EDGE_CDP_PORT}") if GPU else pw.chromium.launch(headless="--headed" not in sys.argv)
            try:
                run(browser, names, errors)
            finally:
                if GPU:
                    try:
                        browser.new_browser_cdp_session().send("Browser.close")
                    except Exception:
                        pass
                else:
                    browser.close()
    finally:
        if edge:
            edge.wait(timeout=15)
        if server:
            server.terminate()
    return finish(errors)


def run(browser, names, errors):

    print("== core build: no in-tab model")
    page = browser.new_page()
    page.goto(rel_url(CORE) if SERVE else CORE.as_uri())
    check("core: no backend select, no engine, no wllama code",
          page.evaluate("() => !document.getElementById('settingBackend') && !window.__WLLAMA_INLINE__ && typeof WLLAMA === 'undefined' && typeof SETTINGS.backend === 'undefined'"))
    page.close()

    print(f"== wllama build: {APP.name} ({APP.stat().st_size / 1e6:.1f} MB)")
    page = browser.new_context(viewport={"width": 1400, "height": 1000}).new_page()
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.on("console", lambda m: m.type == "error" and errors.append("console: " + m.text))
    page.goto(rel_url(APP) if SERVE else APP.as_uri())
    RESULT["page"] = page.evaluate("() => ({ isolated: crossOriginIsolated, threads: navigator.hardwareConcurrency, ua: navigator.userAgent })")
    print(f"  page: {RESULT['page']}")
    t0 = time.time()
    wait_until(page, "() => PY.state === 'idle'", 180, "Linux to boot")
    RESULT["bootS"] = round(time.time() - t0, 1)
    print(f"  Linux idle after {RESULT['bootS']} s")
    page.click("#settingsBtn")
    page.select_option("#settingBackend", "wllama")
    check("settings: the in-tab group replaces the endpoint fields",
          page.evaluate("() => !document.getElementById('wllamaSettingsGroup').hidden && document.getElementById('apiSettingsGroup').hidden"))
    page.fill("#wllamaCtx", str(CTX))
    gpu_offered = page.evaluate("() => WLLAMA_HAS_WEBGPU")
    # Headless Chromium may offer WebGPU on a software adapter, far slower than the CPU.
    page.evaluate("(on) => { const c = document.getElementById('wllamaGpu'); if (!c.disabled) c.checked = on; }", GPU)
    print(f"  WebGPU offered: {gpu_offered}; used: {GPU and gpu_offered}")
    print(f"  loading {GGUF.name} ({GGUF.stat().st_size / 1e6:.0f} MB), context {CTX} …")
    t0 = time.time()
    if SERVE:
        page.fill("#wllamaUrl", rel_url(GGUF))
        page.click("#wllamaUrlBtn")
    else:
        page.set_input_files("#wllamaFileInput", str(GGUF))
    status = wait_until(page, "() => !WLLAMA.loading && (WLLAMA.inst ? 'ready' : document.getElementById('wllamaStatus').textContent.startsWith('❌') ? 'failed' : '')",
                        600, "the model to load", every=1, progress="() => document.getElementById('wllamaStatus').textContent")
    RESULT["loadS"] = round(time.time() - t0, 1)
    load_text = page.evaluate("() => document.getElementById('wllamaStatus').textContent")
    print(f"  {load_text}")
    check("the model loads", status == "ready", load_text)
    if status != "ready":
        return
    info = page.evaluate("() => ({ nCtx: WLLAMA.nCtx, gpu: WLLAMA.gpu, template: WLLAMA.template.length, arch: WLLAMA.arch, tools: REASONING.tools, reasoning: REASONING.state, levels: REASONING.levels })")
    RESULT["model_info"] = info
    print(f"  model: {info}")
    check("the context size comes from the loaded model", info["nCtx"] >= 4096, info)
    check("the GGUF has a chat template", info["template"] > 0, info)
    page.select_option("#settingToolMode", "auto")
    page.fill("#settingTimeout", "120")
    page.fill("#settingStepLimit", "8")
    page.click("#settingSave")
    time.sleep(0.3)
    badge = page.evaluate("() => [document.getElementById('modelBadge').textContent, document.getElementById('localBadge').hidden, document.getElementById('localBadge').textContent, document.getElementById('cloudWarning').hidden]")
    check("header: the model in this tab, no cloud warning", GGUF.name in badge[0] and "in this tab" in badge[0] and not badge[1] and "in this tab" in badge[2] and badge[3], badge)
    check("context limit = the loaded model's", page.evaluate("() => currentContextLimit()") == info["nCtx"], page.evaluate("() => currentContextLimit()"))
    page.select_option("#autonomySelect", "autopilot")
    page.select_option("#effortSelect", EFFORT)

    for i, name in enumerate(names):
        spec = TASKS[name]
        print(f"== task {name}: {spec['task']}")
        if i:
            page.evaluate("() => document.getElementById('newSessionBtn').click()")
            time.sleep(0.5)
            if page.evaluate("() => document.getElementById('confirmModal').classList.contains('active')"):
                page.click("#confirmOk")
            wait_until(page, "() => PY.state === 'idle' && !S.task", 180, "a new session")
        t0 = time.time()
        page.fill("#taskInput", spec["task"])
        page.click("#sendBtn")
        st = wait_until(page, "() => ['done', 'paused', 'error', 'awaiting-user', 'awaiting-approval', 'stopped'].includes(S.status) && S.status",
                        900, f"task {name}", every=1, progress="() => `status ${S.status}, step ${S.stepCount}, ${RUN.activity || ''}`")
        secs = round(time.time() - t0, 1)
        steps = page.evaluate("""() => S.timeline.filter(t => t.type === 'step').map(t => ({ n: t.n, kind: t.kind, lang: t.lang || '', protocol: t.protocol,
            status: t.status || '', reasoning: (t.reasoning || '').length, thinkInContent: /<think>/.test(t.content || ''), code: (t.proposedCode || '').slice(0, 300), output: (t.output || '').slice(-500), stats: t.stats || null }))""")
        out = "\n".join(s["output"] for s in steps)
        ok = st == "done" and bool(spec["check"](page, out))
        for s in steps:
            stt = s["stats"] or {}
            print(f"    step {s['n']} {s['kind']}{'/' + s['lang'] if s['lang'] else ''} ({s['protocol']}) · {stt.get('prompt', 0)} prompt tok · {stt.get('completion', 0)} out · {stt.get('tps', 0)} tok/s · {stt.get('ttftMs', 0)} ms to first token · {s['reasoning']} chars of reasoning")
        errs = page.evaluate("() => S.timeline.filter(t => t.type === 'error').map(t => t.text + ' | ' + (t.hint || ''))")
        files = page.evaluate("() => Object.fromEntries([...WS.files.keys()].slice(0, 20).map(p => [p, new TextDecoder().decode(WS.blobs.get(WS.files.get(p).hash)).slice(0, 200)]))")
        answer = page.evaluate("() => (S.timeline.filter(t => t.type === 'step' && t.kind === 'final').pop() || {}).content || ''")
        if EFFORT not in ("off", "default"):
            check(f"task {name}: reasoning arrives as reasoning, not in the answer", any(x["reasoning"] for x in steps) and not any(x["thinkInContent"] for x in steps), steps)
        check(f"task {name}: {st} in {secs} s, checked", ok, {"status": st, "errors": errs, "files": files, "answer": answer, "steps": steps})
        RESULT["tasks"].append({"task": name, "status": st, "ok": ok, "seconds": secs, "steps": steps, "errors": errs, "files": files, "answer": answer})
        if i == 0:
            lock = page.evaluate("() => CONN.policy")
            check("lock: connect-src blob: data: once the task started", lock == "connect-src blob: data:", lock)
            fetched = page.evaluate("() => fetch('https://example.com/').then(() => 'reached', e => 'blocked: ' + e.message)")
            check("lock: the internet is unreachable from the tab", fetched.startswith("blocked"), fetched)
    shots = ROOT / "tests" / "results"
    shots.mkdir(parents=True, exist_ok=True)
    page.screenshot(path=str(shots / f"e2e_wllama-{time.strftime('%Y%m%d-%H%M%S')}.png"))


def finish(errors):
    real = [e for e in errors if "Content Security Policy" not in e and "example.com" not in e]
    check("no page errors", not real, real[:5])
    out = ROOT / "tests" / "results" / f"e2e_wllama-{time.strftime('%Y%m%d-%H%M%S')}.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(RESULT, indent=1))
    print(f"\n{'ALL PASSED' if not FAILS else str(len(FAILS)) + ' FAILED: ' + ', '.join(FAILS)} · results in {out}")
    sys.exit(1 if FAILS else 0)


if __name__ == "__main__":
    main()
