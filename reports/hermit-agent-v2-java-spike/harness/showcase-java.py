"""Showcase tasks against a real model: what v2 can do that v1 can't, end to end.

    ../benchmark/.venv/bin/python -W ignore tests/showcase.py [--url http://127.0.0.1:9931/v1]
        [--model NAME] [--app dist/hermit-agent-v2.html] [--task primes,git,sqlite,make] [--headed]
        [--shots DIR] [--timeout 60] [--steps 25] [--frames] [--viewport 1600x1000] [--zoom 1.12] [--dark]

Opens the built file from file:// in Chromium, sets the endpoint, runs each task on
Autopilot (nothing is held: the workspace starts empty or with the task's own data) and
checks the result in the workspace. Screenshots of the finished timeline and the Linux
panel go to --shots (default tests/results/showcase-<time>/). The result per task (steps,
time, check, the final answer) is printed and written there as results.json.
With --frames, every task also records the page as JPEG frames (CDP screencast, only when
something changes) into <task>-frames/ with frames.json (timestamps) and events.json (status,
steps and Linux state over time), raw material for the project page's videos.
Start long runs detached and watch the log.
"""
import json
import pathlib
import sys
import time

from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(line_buffering=True)
ROOT = pathlib.Path(__file__).resolve().parents[3] / "hermit-agent-v2"   # with java-build.patch applied


def arg(name, default):
    return sys.argv[sys.argv.index(name) + 1] if name in sys.argv else default


URL = arg("--url", "http://127.0.0.1:9931/v1")
MODEL = arg("--model", "")
APP = pathlib.Path(arg("--app", str(ROOT / "dist" / "hermit-agent-v2-java.html"))).resolve()
SHOTS = pathlib.Path(arg("--shots", str(ROOT / "tests" / "results" / f"showcase-{time.strftime('%Y%m%d-%H%M%S')}")))
STEP_TIMEOUT = int(arg("--timeout", "60"))
STEP_LIMIT = int(arg("--steps", "25"))
EFFORT = arg("--effort", "")   # the agent's reasoning level: default/off/low/medium/high ("high" = the template's maximum, e.g. xhigh)
MAX_STEPS = int(arg("--max-steps", "0"))   # >STEP_LIMIT: at the step limit, press Continue (25 more each time) up to this total
RESUME = arg("--resume", "")              # a saved workspace dir (results/<run>/workspace): uploaded, and the task becomes "continue"
RESUME_NOTE = ("Continue this project. An earlier run worked on it and stopped at its step limit; its files are in the workspace "
               "(the Linux state is fresh: no server runs, /tmp is empty). Check what exists and works, then finish what is missing "
               "and test everything as the task says. The original task:\n\n")
FRAMES = "--frames" in sys.argv
VW, VH = (int(x) for x in arg("--viewport", "1400x1000").split("x"))  # in device pixels
ZOOM = arg("--zoom", "")  # CSS zoom: larger UI in sharp frames (a device scale factor gives CSS-pixel screencast frames)

SALES_CSV = "date,region,product,units,price\n" + "\n".join(
    f"2026-{m:02d}-{d:02d},{r},{p},{(m * 7 + d * 3 + len(r) * len(p)) % 40 + 1},{pr}"
    for m in range(1, 13) for d in (3, 17) for r, p, pr in (("north", "tea", 4.5), ("south", "coffee", 6.0), ("east", "cocoa", 5.25))) + "\n"


def has_vue_app(page):
    """createApp in static/index.html or in a static/*.js file of the agent's own (Vue itself excluded)."""
    names = page.evaluate("() => [...WS.files.keys()]")
    own = ["static/index.html"] + [n for n in names if n.startswith("static/") and n.endswith(".js") and "vue." not in n]
    return any("createApp" in (file_text(page, n) or "") for n in own)


def file_text(page, path):
    return page.evaluate("(p) => { const f = WS.files.get(p); return f ? new TextDecoder().decode(WS.blobs.get(f.hash)) : null; }", path)


def has_files(page, *paths):
    return page.evaluate("(ps) => ps.every(p => WS.files.has(p))", list(paths))


TASKS = {
    "tracker": {
        "task": "Build a small issue tracker web app, as a realistic test of Java development.\n"
                "Backend: Java 21 with only the JDK and the SQLite JDBC driver (com.sun.net.httpserver, no frameworks). Organise the code in packages "
                "under src/main/java: model, repository (JDBC with prepared statements), service (the business rules) and http (the handlers). "
                "Create the database schema on startup.\n"
                "Data: projects (unique name), issues (project, title, description, priority low/medium/high, status, created time) and comments on issues.\n"
                "Rules: an issue's status moves only open -> in_progress -> done, or from in_progress back to open; any other change is rejected with 409. "
                "A title is required (400). Deleting a project that still has issues that aren't done is rejected with 409.\n"
                "REST API (JSON): create, list, rename and delete projects; list a project's issues with optional filters ?status=, ?priority= and ?q= "
                "(text search in title and description) and paging ?limit= and ?offset=; create, update, change the status of and delete issues; "
                "add and list comments; GET /api/projects/{id}/stats with the issue counts per status.\n"
                "Frontend: static/index.html with Vue 3 (served by the backend, no CDN): pick or create a project; a board with one column per status; "
                "create issues; move them between statuses, showing the server's error when a move isn't allowed; open an issue to see and add comments; "
                "filter and search.\n"
                "Tests: JUnit unit tests for the service rules under src/test/java, and api-test.sh, which starts the server on a fresh database, "
                "exercises every endpoint with curl including the error cases, stops the server and fails on any mismatch. "
                "Write build.sh to compile, run the unit tests and build the bundle. Run everything and fix what fails.\n"
                "Bundle: build dist/issue-tracker-1.0.zip for deployment. Unzipped on any machine with Java 21 or newer, java -jar issue-tracker.jar "
                "(or the included start.sh) must start the app with nothing else installed: the frontend and the SQLite driver go inside the jar; "
                "the port and the database file can be set with environment variables. Prove it: unpack the zip into a fresh folder outside the project, "
                "start it from there and run api-test.sh against it. Finish with README.md (build, test, deploy).",
        "files": {},
        "check": lambda page: (lambda ks: any(k.startswith("src/main/java/") and k.endswith(".java") for k in ks)
                               and any(k.startswith("src/test/java/") and k.endswith(".java") for k in ks))(page.evaluate("() => [...WS.files.keys()]"))
                 and has_files(page, "dist/issue-tracker-1.0.zip", "api-test.sh", "build.sh", "README.md", "static/index.html")
                 and has_vue_app(page),
    },
    "shop": {
        "task": "Build a small stock and order management web app for a shop, as a realistic test of Java development.\n"
                "Backend: Java 21 with only the JDK and the SQLite JDBC driver (com.sun.net.httpserver, no frameworks). Organise the code in packages "
                "under src/main/java: model, repository (JDBC with prepared statements), service (the business rules), auth and http (the handlers). "
                "Create the database schema on startup.\n"
                "Data: users (unique username, password stored as a salted PBKDF2 hash from javax.crypto, role admin or clerk); products (unique sku, "
                "name, price in cents, stock, reorder level); orders (customer name, status, created time) with order lines (product, quantity, the unit "
                "price at the time the line was added); stock movements (product, change, reason, user, time) for every change of stock.\n"
                "Auth: POST /api/login returns a random session token (sessions live in memory, POST /api/logout ends one); every other /api call needs "
                "Authorization: Bearer <token>, else 401. Only admins may create, edit and delete products, import products and manage users; a clerk gets 403. "
                "On the first start, with no users in the database, create the user admin with the password from ADMIN_PASSWORD (default admin).\n"
                "Rules: an order moves draft -> placed -> shipped, and draft or placed -> cancelled; anything else is 409. Lines can be added, changed and "
                "removed only while the order is a draft (409), quantity at least 1 and price above 0 (400), an empty order can't be placed (409). Placing "
                "takes the stock of every line in one transaction: if any product has too little, the answer is 409 naming the product and nothing changes. "
                "Cancelling a placed order puts the stock back. Manual stock adjustments (with a reason) never take stock below 0 (409). A product used in "
                "any order can't be deleted (409). Every stock change writes a stock movement.\n"
                "REST API (JSON): products: list with ?q= (sku or name), ?lowStock=true (stock at or below the reorder level), ?sort=name|sku|stock and "
                "paging ?limit= and ?offset=, plus create, get, update, delete, POST /api/products/{id}/adjust and GET /api/products/{id}/movements; "
                "GET /api/products/export.csv and POST /api/products/import (CSV with a header row; a new sku is created, a known one updated; if any row is "
                "invalid nothing is imported and the answer is 400 naming the row); orders: list with ?status=, create, get with its lines and total, delete "
                "(drafts only), add, change and remove lines, POST /api/orders/{id}/place, /ship and /cancel; users (admin): list, create, change role, delete, "
                "but never the last admin (409); GET /api/reports/summary with order counts per status, the revenue of shipped orders and the low-stock "
                "products.\n"
                "Frontend: static/index.html with Vue 3 (served by the backend, no CDN), a single page with a login form and views for products (search, "
                "low-stock filter, sorting, paging, stock adjustment with its history, and for admins create, edit, delete and CSV import and export), orders "
                "(create a draft, add and change lines, see the total, place, ship and cancel, showing the server's error when a step isn't allowed), a "
                "dashboard with the summary, and for admins the users. A clerk doesn't see admin actions, but the server checks them anyway. Log out.\n"
                "Tests: JUnit unit tests for the service rules under src/test/java (the order transitions, placing with and without enough stock, cancelling, "
                "the CSV import), and api-test.sh, which starts the server on a fresh database, exercises every endpoint with curl including the error "
                "cases (400, 401, 403, 404, 409) as admin and as clerk, stops the server and fails on any mismatch. Write build.sh to compile, run the "
                "unit tests and build the bundle. Run everything and fix what fails.\n"
                "Bundle: build dist/shop-1.0.zip for deployment. Unzipped on any machine with Java 21 or newer, java -jar shop.jar (or the included start.sh) "
                "must start the app with nothing else installed: the frontend and the SQLite driver go inside the jar; the port, the database file and the "
                "admin password can be set with environment variables. Prove it: unpack the zip into a fresh folder outside the project, start it from there "
                "and run api-test.sh against it. Finish with README.md (build, test, deploy, the API).",
        "files": {},
        "check": lambda page: (lambda ks: any(k.startswith("src/main/java/") and k.endswith(".java") for k in ks)
                               and any(k.startswith("src/test/java/") and k.endswith(".java") for k in ks))(page.evaluate("() => [...WS.files.keys()]"))
                 and has_files(page, "dist/shop-1.0.zip", "api-test.sh", "build.sh", "README.md", "static/index.html")
                 and has_vue_app(page),
    },
    "javaweb": {
        "task": "Build a small todo web app as a test of Java development. Backend: Java 21 with only the JDK "
                "(com.sun.net.httpserver.HttpServer, no frameworks), storing todos in an SQLite database todos.db through JDBC. "
                "REST API: GET /api/todos, POST /api/todos (JSON body with a title), PUT /api/todos/{id} (toggle done), DELETE /api/todos/{id}. "
                "Frontend: a single static/index.html using Vue 3 (served by the backend, no CDN) to list, add, toggle and delete todos. "
                "Put the Java sources under src/, and write run.sh to compile and start it. "
                "Then write test.sh, a bash script that starts the server, exercises every endpoint with curl, checks the answers "
                "and the static page, stops the server and fails on any mismatch. Run the tests and fix anything that fails. "
                "Finish with a short README.md.",
        "files": {},
        "check": lambda page: any(p.startswith("src/") and p.endswith(".java") for p in page.evaluate("() => [...WS.files.keys()]"))
                 and has_files(page, "static/index.html", "run.sh", "test.sh", "README.md")
                 and has_vue_app(page),
    },
    "primes": {
        "task": "Write a C program primes.c that counts the primes below 10,000,000 with a sieve of Eratosthenes and prints the count. "
                "Compile it with tcc and time it. Then do the same in Python (primes.py) and time that too. "
                "Write the two timings and the speed-up into report.md.",
        "files": {},
        "check": lambda page: has_files(page, "primes.c", "primes.py", "report.md") and "664579" in (file_text(page, "report.md") or "") + json.dumps(page.evaluate("() => S.timeline.map(t => t.output || '')")),
    },
    "git": {
        "task": "Create a small Python package 'textstats' in this workspace with a function word_count(text) and a unittest test file. "
                "Run the tests. Then make it a git repository and commit everything with a sensible message. Finish with the output of git log --oneline.",
        "files": {},
        "check": lambda page: any(p.endswith(".git/HEAD") for p in page.evaluate("() => [...WS.files.keys()]")) and any("textstats" in p for p in page.evaluate("() => [...WS.files.keys()]")),
    },
    "sqlite": {
        "task": "Load sales.csv into an SQLite database sales.db using the sqlite3 command-line tool. "
                "With SQL, find the revenue (units * price) per region and per month, and the best month overall. "
                "Write the answers as tables into report.md.",
        "files": {"sales.csv": SALES_CSV},
        "check": lambda page: has_files(page, "sales.db", "report.md") and "north" in (file_text(page, "report.md") or "").lower(),
    },
    "make": {
        "task": "Write a small C tool wcl that counts the lines, words and bytes of the files it is given, like wc. "
                "Split it into src/main.c, src/count.c and src/count.h, and write a Makefile that builds it with tcc. Build it with make. "
                "Then write test.sh, a bash script that runs ./wcl and wc on three sample files you create and fails when the numbers differ. "
                "Run the tests and fix anything that fails. Finally commit everything to a new git repository.",
        "files": {},
        "check": lambda page: has_files(page, "Makefile", "src/main.c", "src/count.c", "src/count.h", "test.sh")
                 and any(p.endswith(".git/HEAD") for p in page.evaluate("() => [...WS.files.keys()]")),
    },
}


class Recorder:
    """CDP screencast to JPEG files plus a state log; frames arrive only while Playwright is called."""

    def __init__(self, page, folder):
        self.page, self.dir, self.frames, self.events, self.t0 = page, folder, [], [], time.time()
        folder.mkdir(parents=True, exist_ok=True)
        self.cdp = page.context.new_cdp_session(page)
        self.cdp.on("Page.screencastFrame", self.frame)
        self.cdp.send("Page.startScreencast", {"format": "jpeg", "quality": 92, "maxWidth": VW, "maxHeight": VH})

    def frame(self, ev):
        import base64
        n = len(self.frames)
        (self.dir / f"{n:05d}.jpg").write_bytes(base64.b64decode(ev["data"]))
        self.frames.append([f"{n:05d}.jpg", round(ev["metadata"]["timestamp"], 3)])
        try:
            self.cdp.send("Page.screencastFrameAck", {"sessionId": ev["sessionId"]})
        except Exception:
            pass

    def note(self, what):
        self.events.append([round(time.time(), 3), what])

    def stop(self):
        try:
            self.cdp.send("Page.stopScreencast")
        except Exception:
            pass
        (self.dir / "frames.json").write_text(json.dumps(self.frames))
        (self.dir / "events.json").write_text(json.dumps(self.events, indent=0))


def wait_done(page, timeout, rec=None):
    end = time.time() + timeout
    last = lastx = None
    logged = page.evaluate("() => S.stepCount")   # a Continue: the earlier steps are logged already
    while time.time() < end:
        st = page.evaluate("() => [S.status, S.stepCount]")
        if st != last:
            print(f"    status {st[0]}, {st[1]} steps", flush=True)
            last = st
            # What each finished step did: kind, language, status, first code line, last output line.
            for s in page.evaluate("""(from) => S.timeline.filter(t => t.type === 'step' && t.n > from && t.status && t.status !== 'running')
                    .map(t => ({ n: t.n, kind: t.kind, lang: t.lang || '', status: t.status,
                                 code: ((t.proposedCode || '').split('\\n').find(l => l.trim()) || '').slice(0, 140),
                                 out: ((t.output || '').trim().split('\\n').pop() || '').slice(0, 160) }))""", logged):
                print(f"      step {s['n']} {s['kind']} {s['lang']} {s['status']}: {s['code']} -> {s['out']}", flush=True)
                logged = max(logged, s["n"])
        if rec:
            x = page.evaluate("""() => { const t = S.timeline.filter(i => i.type === 'step').pop() || {};
                return [S.status, S.stepCount, PY.state, t.n || 0, t.kind || '', t.lang || '', t.status || ''] }""")
            if x != lastx:
                rec.note(x)
                lastx = x
        if st[0] in ("done", "paused", "error", "awaiting-user", "awaiting-approval"):
            return st[0]
        page.wait_for_timeout(250 if rec else 1000)
    return "timeout"


def main():
    names = arg("--task", ",".join(TASKS)).split(",")
    SHOTS.mkdir(parents=True, exist_ok=True)
    results = []
    with sync_playwright() as pw:
        browser = pw.chromium.launch(headless="--headed" not in sys.argv)
        for name in names:
            spec = TASKS[name]
            print(f"== {name}: {spec['task'][:90]}…")
            page = browser.new_context(viewport={"width": VW, "height": VH}, color_scheme="dark" if "--dark" in sys.argv else "light").new_page()
            page.goto(APP.as_uri())
            if ZOOM:  # body is 100dvh tall, which zoom would scale too
                page.add_style_tag(content=f"html {{ zoom: {ZOOM}; }} body {{ height: calc(100dvh / {ZOOM}) !important; }}")
            rec = None
            t_boot = time.time()
            while page.evaluate("() => PY.state") != "idle":
                if time.time() - t_boot > 120:
                    sys.exit("Linux didn't boot")
                time.sleep(0.2)
            page.click("#settingsBtn")
            page.fill("#settingUrl", URL)
            page.fill("#settingModelInput", MODEL)
            page.fill("#settingTimeout", str(STEP_TIMEOUT))
            page.fill("#settingStepLimit", str(STEP_LIMIT))
            page.click("#settingSave")
            page.select_option("#autonomySelect", "autopilot")
            if EFFORT:
                page.evaluate("(v) => { const s = document.getElementById('effortSelect'); s.value = v; s.dispatchEvent(new Event('change')); }", EFFORT)
                page.evaluate("async () => { await ensureReasoningProbe(); }")
                print(f"   effort {EFFORT}: sends {json.dumps(page.evaluate('() => currentReasoningParams()'))} (template levels {page.evaluate('() => REASONING.levels')})", flush=True)
            if RESUME:
                import base64 as _b64
                root = pathlib.Path(RESUME)
                items = [[str(f.relative_to(root)), _b64.b64encode(f.read_bytes()).decode()] for f in sorted(root.rglob("*")) if f.is_file()]
                page.evaluate("""async (fs) => { const r = await addUserFiles(fs.map(([p, b]) => ({ path: p, bytes: Uint8Array.from(atob(b), c => c.charCodeAt(0)) })), 'user'); reportUpload(r); }""", items)
                while page.evaluate("() => WS.files.size") < len(items):
                    time.sleep(0.2)
                print(f"   resumed from {root}: {len(items)} files", flush=True)
                spec = dict(spec, task=RESUME_NOTE + spec["task"])
            if spec["files"]:
                page.set_input_files("#wsFileInput", files=[{"name": n, "mimeType": "text/plain", "buffer": t.encode()} for n, t in spec["files"].items()])
                while not page.evaluate("(ns) => ns.every(n => WS.files.has(n))", list(spec["files"])):
                    time.sleep(0.2)
            if FRAMES:
                rec = Recorder(page, SHOTS / f"{name}-frames")
                page.wait_for_timeout(600)
                rec.note("typing")
                page.type("#taskInput", spec["task"], delay=12)
                page.wait_for_timeout(500)
            else:
                page.fill("#taskInput", spec["task"])
            t0 = time.time()
            if rec:
                rec.note("send")
            page.click("#sendBtn")
            status = wait_done(page, STEP_LIMIT * (STEP_TIMEOUT + 120), rec)
            while status == "paused" and MAX_STEPS and page.evaluate("() => atStepLimit()") and page.evaluate("() => S.stepCount") < MAX_STEPS:
                more = min(25, MAX_STEPS - page.evaluate("() => S.stepCount"))
                print(f"   step limit reached: Continue with {more} more steps", flush=True)
                page.evaluate("(n) => continueAfterLimit(n)", more)
                status = wait_done(page, more * (STEP_TIMEOUT + 120), rec)
            if rec:
                rec.note("end")
                page.wait_for_timeout(2500)  # the final answer settles on screen
                rec.stop()
            secs = round(time.time() - t0, 1)
            ok = bool(spec["check"](page)) if status == "done" else False
            st = page.evaluate("""() => S.timeline.filter(t => t.type === 'step').map(t => ({ n: t.n, kind: t.kind, lang: t.lang || '', status: t.status || '',
                code: (t.proposedCode || '').slice(0, 300), output: (t.output || '').slice(-300) }))""")
            answer = page.evaluate("() => (S.timeline.filter(t => t.type === 'step' && t.kind === 'final').pop() || {}).content || ''")
            shells = sum(1 for s in st if s["lang"] == "sh")
            print(f"  -> {status}, {len(st)} steps ({shells} shell), {secs} s, check {'PASS' if ok else 'FAIL'}")
            page.screenshot(path=str(SHOTS / f"{name}-end.png"))
            page.evaluate("() => { const c = document.querySelector('.step-card'); if (c) c.scrollIntoView(); }")
            page.screenshot(path=str(SHOTS / f"{name}-start.png"))
            files = page.evaluate("() => [...WS.files.keys()].map(p => [p, btoa(Array.from(WS.blobs.get(WS.files.get(p).hash), c => String.fromCharCode(c)).join(''))])")
            import base64
            for p, b64 in files:
                if ".." in p.split("/") or p.startswith("/"):
                    continue
                dest = SHOTS / "workspace" / p
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_bytes(base64.b64decode(b64))
            results.append({"task": name, "status": status, "ok": ok, "seconds": secs, "steps": st, "answer": answer, "model": page.evaluate("() => SETTINGS.model")})
            if name == names[-1]:
                page.click("#linuxBadge")
                time.sleep(0.4)
                page.screenshot(path=str(SHOTS / "linux-panel.png"))
            page.context.close()
        browser.close()
    (SHOTS / "results.json").write_text(json.dumps(results, indent=1))
    print(f"\n{sum(r['ok'] for r in results)}/{len(results)} tasks passed; screenshots and results.json in {SHOTS}")
    sys.exit(0 if all(r["ok"] for r in results) else 1)


if __name__ == "__main__":
    main()
