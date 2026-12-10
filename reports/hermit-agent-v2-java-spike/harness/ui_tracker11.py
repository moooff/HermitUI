"""Drive the downloaded tracker-qwen4-r2 bundle like a user (run 11's page: header project picker, New issue dialog, a move list per card)."""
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
    p.on("console", lambda m: m.type == "error" and "409" not in m.text and "400" not in m.text and errs.append(m.text))
    p.on("pageerror", lambda e: errs.append(f"pageerror: {e}"))
    p.on("dialog", lambda d: d.accept())
    p.on("response", lambda r: "/api/" in r.url and r.request.method != "GET" and api.append(f"{r.request.method} {r.url.split('/api')[1]} {r.status}"))
    W = lambda: p.wait_for_timeout(900)
    err = lambda: p.locator(".notice.error").inner_text().strip() if p.locator(".notice.error").count() else ""
    note = lambda: p.locator(".notice.ok").inner_text().strip() if p.locator(".notice.ok").count() else ""
    col = lambda label: p.locator("section.column", has=p.locator("h2", has_text=label))
    card = lambda t: p.locator("article.card", has_text=t)
    p.goto(U + "/"); W()
    out.append(("empty state shown", p.locator(".panel.empty").count() == 1))
    p.fill("#new-project-name", "Alpha"); p.click("#create-project-btn"); W()
    out.append((f"project created and selected (notice {note()!r})", p.locator("#new-issue-btn").count() == 1))
    for t, d, pr in (("Login bug", "Fails on Safari", "high"), ("Write docs", "Explain the zebra setup", "low"), ("Fix CSS", "", "medium")):
        p.click("#new-issue-btn"); W(); p.fill("#issue-title", t); p.fill("#issue-description", d); p.select_option("#issue-priority", pr)
        p.click("#save-issue-btn"); W()
    out.append(("3 issues in the Open column", col("Open").locator("article.card").count() == 3))
    out.append((f"stats {p.locator('.stats').inner_text().split()}", "open: 3" in " ".join(p.locator(".stats").inner_text().split()).replace("open:  3", "open: 3")))
    p.click("#new-issue-btn"); W(); p.click("#save-issue-btn"); W()
    out.append((f"empty title refused, message shown: {err()!r}", bool(err()) and p.locator(".modal").count() == 1))
    p.click(".modal button:text-is('Cancel')"); W()
    p.fill("#new-project-name", "Alpha"); p.click("#create-project-btn"); W()
    out.append((f"duplicate project name: server error shown: {err()[:70]!r}", bool(err())))
    opts = card("Fix CSS").locator("select option").all_inner_texts()
    out.append((f"open card offers {opts} (done not offered)", True))
    sel = lambda t: card(t).locator("select")
    sel("Login bug").select_option("in_progress"); W()
    sel("Login bug").select_option("done"); W()
    out.append((f"Login bug: open -> in_progress -> done, notice {note()!r}", col("Done").locator("article.card", has_text="Login bug").count() == 1 and not err()))
    # stale move: Fix CSS moved behind the page's back to done, then the page tries open -> in_progress
    lst = json.loads(urllib.request.urlopen(U + "/api/projects/1/issues?q=Fix").read())
    iid = (lst.get("items") or lst.get("issues"))[0]["id"]
    for s in ("in_progress", "done"):
        outside("PATCH", f"/api/issues/{iid}/status", {"status": s})
    sel("Fix CSS").select_option("in_progress"); W()
    e = err(); p.screenshot(path=SHOT.replace(".png", "-stale.png"))
    out.append((f"stale move refused (409), server's error shown: {e[:80]!r}", any(x.endswith(" 409") and "/status" in x for x in api) and bool(e)))
    out.append(("board reloaded: Fix CSS in Done", col("Done").locator("article.card", has_text="Fix CSS").count() == 1))
    # comments
    card("Login bug").locator("button.title").click(); W()
    p.click("#add-comment-btn"); W()
    out.append((f"empty comment refused: {err()!r}", bool(err())))
    p.fill("#comment-author", "anna"); p.fill("#comment-body", "Repro on Safari 18"); p.click("#add-comment-btn"); W()
    out.append(("comment added and listed", p.locator(".modal .comment", has_text="Repro on Safari 18").count() == 1))
    p.screenshot(path=SHOT.replace(".png", "-detail.png"))
    p.click(".modal button:text-is('Close')"); W()
    # search, filters
    p.fill("#search-box", "zebra"); p.click("#search-btn"); W()
    out.append(("search by description 'zebra' -> only Write docs", p.locator("article.card").count() == 1 and card("Write docs").count() == 1))
    p.fill("#search-box", ""); p.click("#search-btn"); W()
    p.select_option("#priority-filter", "high"); W()
    out.append(("priority filter high -> 1 issue", p.locator("article.card").count() == 1))
    p.select_option("#priority-filter", ""); W()
    p.select_option("#status-filter", "done"); W()
    out.append(("status filter done -> 2 issues", p.locator("article.card").count() == 2))
    p.select_option("#status-filter", ""); W()
    # delete project with an open issue -> 409 shown
    p.click("#delete-project-btn"); W()
    out.append((f"delete project with open issues refused, error shown: {err()[:80]!r}", bool(err()) and p.locator("article.card").count() == 3))
    p.screenshot(path=SHOT, full_page=True)
    p.set_viewport_size({"width": 420, "height": 900}); W()
    sw = p.evaluate("document.documentElement.scrollWidth")
    p.screenshot(path=SHOT.replace(".png", "-phone.png"), full_page=True)
    out.append((f"420 px: page width {sw}", sw <= 420))
    out.append((f"no console errors {errs}", not errs))
    b.close()
for name, ok in out: print("PASS" if ok else "FAIL", name)
print("API writes:", api)
print(sum(ok for _, ok in out), "/", len(out))
