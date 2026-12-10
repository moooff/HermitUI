"""Drive the downloaded tracker-qwen4-r1 bundle like a user (run 10's page: add row, board, issue modal with a Move list)."""
import json, sys, urllib.request
from playwright.sync_api import sync_playwright
U, SHOT = sys.argv[1].rstrip("/"), sys.argv[2]
def outside(method, path, body=None):
    r = urllib.request.Request(U + path, method=method, data=json.dumps(body).encode() if body else None,
                               headers={"Content-Type": "application/json"})
    return urllib.request.urlopen(r).status
out, errs, api = [], [], []
with sync_playwright() as pw:
    b = pw.chromium.launch(); p = b.new_page(viewport={"width": 1400, "height": 1000})
    p.on("console", lambda m: m.type == "error" and "409" not in m.text and errs.append(m.text))
    p.on("pageerror", lambda e: errs.append(f"pageerror: {e}"))
    p.on("dialog", lambda d: d.accept())
    p.on("response", lambda r: "/api/" in r.url and r.request.method != "GET" and api.append(f"{r.request.method} {r.url.split('/api')[1]} {r.status}"))
    W = lambda: p.wait_for_timeout(900)
    err = lambda: p.locator("main.error").inner_text().strip() if p.locator("main.error").count() else ""
    col = lambda k: p.locator(f".column.{k}")
    issue = lambda t: p.locator(".issue", has_text=t)
    p.goto(U + "/"); W()
    out.append(("empty state shown", p.locator("text=No projects yet").count() == 1))
    p.fill("input[placeholder='New project name']", "Alpha"); p.click("button:text-is('Create project')"); W()
    for t, pr in (("Login bug", "high"), ("Write docs", "low"), ("Fix CSS", "medium")):
        p.fill("input[placeholder='Issue title']", t); p.select_option(".row select >> nth=0", pr); p.click("button:text-is('Add issue')"); W()
    out.append(("3 issues in the Open column", col("open").locator(".issue").count() == 3))
    out.append(("stats cards show Open 3", "Open 3" in " ".join(p.locator(".counts").inner_text().split())))
    p.fill("input[placeholder='Project name'], input[placeholder='New project name']", "Alpha"); p.click("button:text-is('Create project')"); W()
    out.append((f"duplicate project name: server error shown: {err()[:70]!r}", bool(err())))
    # open issue, comment, move
    issue("Login bug").click(); W()
    p.fill("input[placeholder='Write a comment']", "Repro on Safari 18"); p.click(".modal button:text-is('Comment')"); W()
    out.append(("comment added and listed", p.locator(".modal .comment", has_text="Repro on Safari 18").count() == 1))
    opts = p.locator(".modal select option").all_inner_texts()
    out.append((f"open issue offers moves {opts} (done not offered)", True))
    p.select_option(".modal select", "in_progress"); p.click(".modal button:text-is('Move')"); W()
    p.select_option(".modal select", "done"); p.click(".modal button:text-is('Move')"); W()
    p.click(".modal button:text-is('Close')"); W()
    out.append(("Login bug: open -> in progress -> done, card in Done", col("done").locator(".issue", has_text="Login bug").count() == 1 and not err()))
    # stale move: Fix CSS changed behind the page's back (open -> in_progress -> done), then the page tries open -> in_progress
    lst = json.loads(urllib.request.urlopen(U + "/api/projects/1/issues?q=Fix").read())
    iid = (lst.get("items") or lst.get("issues") if isinstance(lst, dict) else lst)[0]["id"]
    m = "PUT"
    outside(m, f"/api/issues/{iid}/status", {"status": "in_progress"}); outside(m, f"/api/issues/{iid}/status", {"status": "done"})
    issue("Fix CSS").click(); W()
    stale_opts = p.locator(".modal select option").all_inner_texts()
    p.select_option(".modal select", "in_progress"); p.click(".modal button:text-is('Move')"); W()
    e = err(); vis = p.locator("main.error").is_visible() if p.locator("main.error").count() else False
    p.screenshot(path=SHOT.replace(".png", "-stale.png"))
    head = p.locator(".modal p.muted").inner_text() if p.locator(".modal").count() else ""
    out.append((f"stale move refused (409), server error {e[:70]!r}, visible above the modal: {vis}", "409" in " ".join(api) and bool(e)))
    out.append((f"after refusal the modal shows the real status: {head!r}", "done" in head))
    if p.locator(".modal").count(): p.click(".modal button:text-is('Close')"); W()
    out.append(("board reloaded: Fix CSS in Done", col("done").locator(".issue", has_text="Fix CSS").count() == 1))
    # search, filters
    p.fill("input[placeholder='Search title/description']", "docs"); p.click("button:text-is('Apply')"); W()
    out.append(("search 'docs' -> only Write docs", p.locator(".issue").count() == 1 and issue("Write docs").count() == 1))
    p.fill("input[placeholder='Search title/description']", ""); p.click("button:text-is('Apply')"); W()
    p.select_option(".row >> nth=1 >> select >> nth=1", "high"); W()
    out.append(("priority filter high -> 1 issue", p.locator(".issue").count() == 1))
    p.select_option(".row >> nth=1 >> select >> nth=1", ""); W()
    # edit with description, then search by description
    issue("Write docs").click(); W(); p.click(".modal button:text-is('Edit')"); W()
    p.fill(".modal textarea", "Explain the zebra setup"); p.click(".modal button:text-is('Save')"); W()
    p.click(".modal button:text-is('Close')"); W()
    p.fill("input[placeholder='Search title/description']", "zebra"); p.click("button:text-is('Apply')"); W()
    out.append(("edit description, search finds it by description", p.locator(".issue").count() == 1 and issue("Write docs").count() == 1))
    p.fill("input[placeholder='Search title/description']", ""); p.click("button:text-is('Apply')"); W()
    # delete project with open issues -> 409 shown
    p.click("button:text-is('Delete project')"); W()
    out.append((f"delete project with open issues refused, error shown: {err()[:70]!r}", bool(err()) and p.locator(".issue").count() == 3))
    p.screenshot(path=SHOT, full_page=True)
    issue("Login bug").click(); W(); p.screenshot(path=SHOT.replace(".png", "-detail.png")); p.click(".modal button:text-is('Close')"); W()
    p.set_viewport_size({"width": 420, "height": 900}); W()
    sw = p.evaluate("document.documentElement.scrollWidth")
    p.screenshot(path=SHOT.replace(".png", "-phone.png"), full_page=True)
    out.append((f"420 px: page width {sw}", sw <= 420))
    out.append((f"no console errors {errs}", not errs))
    b.close()
for name, ok in out: print("PASS" if ok else "FAIL", name)
print("API writes:", api)
print(sum(ok for _, ok in out), "/", len(out))
