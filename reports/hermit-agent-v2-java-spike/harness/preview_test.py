"""Preview prototype test: check-page in the guest against the two agent-built issue trackers,
then the visible Preview pane driven by Playwright."""
import pathlib, sys, time
from playwright.sync_api import sync_playwright
sys.stdout.reconfigure(line_buffering=True)
L = pathlib.Path(__file__).resolve().parent
APP = pathlib.Path(sys.argv[1]).resolve()
JARS = {"r1.jar": L / "results/tracker-r1/workspace/dist/issue-tracker.jar", "r2.jar": L / "results/tracker-r2/workspace/dist/issue-tracker.jar"}
WAIT = "for i in $(seq 1 90); do curl -s -o /dev/null http://localhost:{p}/api/projects && break; sleep 1; done; "
STEPS = [
    ("r2 (broken page)", "cd /workspace; PORT=8080 DB_FILE=/tmp/r2.db nohup java -jar r2.jar > /tmp/r2.log 2>&1 & echo $! > /tmp/r2.pid; " + WAIT.format(p=8080) +
     "time check-page http://localhost:8080/ --fill \"input[placeholder='new project name']\" Alpha --click 'text=Create project'; echo \"exit $?\"; kill $(cat /tmp/r2.pid)"),
    ("r1 (working page)", "cd /workspace; PORT=8081 DB=/tmp/r1.db nohup java -jar r1.jar > /tmp/r1.log 2>&1 & echo $! > /tmp/r1.pid; " + WAIT.format(p=8081) +
     "time check-page http://localhost:8081/ --fill \"input[placeholder='new project name']\" Alpha --click 'text=+ New project' "
     "--fill \"input[placeholder='title (required)']\" 'Login bug' --click 'text=Add'; echo \"exit $?\""),
    ("no server", "check-page --port 8099 /; echo \"exit $?\""),
]


def run(page, cmd):
    return page.evaluate("async (c) => (await runInWorker(c, { lang: 'sh', timeoutMs: 600000, step: 1 })).output", cmd)


with sync_playwright() as pw:
    b = pw.chromium.launch()
    page = b.new_page(viewport={"width": 1400, "height": 1000})
    page.goto(APP.as_uri())
    t = time.time()
    while page.evaluate("() => PY.state") != "idle":
        if time.time() - t > 180: sys.exit("no boot")
        time.sleep(0.2)
    page.set_input_files("#wsFileInput", files=[{"name": n, "mimeType": "application/java-archive", "buffer": p.read_bytes()} for n, p in JARS.items()])
    while not page.evaluate("() => WS.files.has('r1.jar') && WS.files.has('r2.jar')"): time.sleep(0.2)
    for name, cmd in STEPS:
        print(f"===== {name}")
        t = time.time()
        print(run(page, cmd).strip()[-4000:])
        print(f"   ({time.time() - t:.1f} s)")
    # The visible pane, against r1 still running on 8081.
    print("===== Preview pane")
    page.click("#previewBadge")
    page.fill("#previewPort", "8081"); page.click("#previewReload")
    fr = page.frame_locator(".preview-frame")
    fr.locator(".board").wait_for(timeout=60000)
    fr.locator("input[placeholder='title (required)']").fill("Write docs")
    fr.locator(".newissue button.primary").click()
    fr.locator(".card:has-text('Write docs')").wait_for(timeout=30000)
    fr.locator(".card:has-text('Login bug')").click()
    page.wait_for_timeout(1500)
    print("status:", page.locator("#previewStatus").inner_text())
    print("log tail:", page.locator("#previewLog").inner_text()[-600:])
    page.screenshot(path=str(L / "preview-pane.png"))
    b.close()
