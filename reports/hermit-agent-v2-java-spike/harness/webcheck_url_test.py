import pathlib, sys, time
from playwright.sync_api import sync_playwright
with sync_playwright() as pw:
    b = pw.chromium.launch(); page = b.new_page(); page.goto(pathlib.Path(sys.argv[1]).resolve().as_uri())
    while page.evaluate("() => PY.state") != "idle": time.sleep(0.2)
    print(page.evaluate("async (c) => (await runInWorker(c, { lang: 'sh', timeoutMs: 60000, step: 1 })).output", "webcheck http://localhost:8080/; echo exit $?; printf 'let a = 1;\\nconsole.log(b);\\n' > /tmp/x.js; webcheck /tmp/x.js; echo exit $?"))
    b.close()
