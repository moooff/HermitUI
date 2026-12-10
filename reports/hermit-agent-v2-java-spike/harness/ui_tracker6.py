"""Drive the downloaded tracker6-r1 bundle like a user: stale move and forbidden delete included."""
import json, sys, urllib.request
from playwright.sync_api import sync_playwright
U, SHOT = sys.argv[1], sys.argv[2]
errs, out, api = [], [], []
def outside(method, path, body):   # another user, behind the page's back
    r = urllib.request.Request(U.rstrip("/") + path, method=method, data=json.dumps(body).encode(), headers={"Content-Type": "application/json"})
    return urllib.request.urlopen(r).status
with sync_playwright() as pw:
    b = pw.chromium.launch(); p = b.new_page(viewport={"width": 1400, "height": 1000})
    p.on("console", lambda m: m.type == "error" and "status of 409" not in m.text and errs.append(m.text))
    p.on("pageerror", lambda e: errs.append(f"pageerror: {e}"))
    p.on("dialog", lambda d: d.accept("Alpha renamed") if d.type == "prompt" else d.accept())
    p.on("response", lambda r: "/api/" in r.url and r.request.method != "GET" and api.append(f"{r.request.method} {r.url.split('/api')[1]} {r.status}"))
    W = lambda: p.wait_for_timeout(900)
    col = lambda label: p.locator(".col", has=p.locator("h3", has_text=label)).locator(".card")
    banner = lambda: (p.locator(".error").inner_text().strip() if p.locator(".error").count() else "")
    p.goto(U); W()
    p.fill("input[placeholder='New project name']", "Alpha"); p.click("button:text-is('Create project')"); W()
    for t, d in (("Login bug", "Fails on Safari"), ("Write docs", ""), ("Fix CSS", "")):
        p.fill("input[placeholder='Issue title (required)']", t); p.fill("input[placeholder='Description']", d); p.click("button:text-is('Create issue')"); W()
    out.append(("3 issues created", p.locator(".card").count() == 3))
    p.click("button:text-is('Create issue')"); W()
    out.append((f"empty title: error shown {banner()[:60]!r}", bool(banner())))
    p.locator(".card", has_text="Login bug").locator("button:text-is('Start')").click(); W()
    p.locator(".card", has_text="Login bug").locator("button:text-is('Done')").click(); W()
    out.append(("Start then Done: Login bug is done, no move buttons left",
                p.locator(".card", has_text="Login bug").locator("button").all_inner_texts() == ["Details"]))
    # Stale board: someone else starts "Fix CSS"; our page still shows Start -> server says 409
    iid = int(p.locator(".card", has_text="Fix CSS").locator(".meta").inner_text().split("#")[1].split()[0])
    outside("PATCH", f"/api/issues/{iid}/status", {"status": "in_progress"})
    p.locator(".card", has_text="Fix CSS").locator("button:text-is('Start')").click(); W()
    out.append((f"stale move: the server's error is shown {banner()[:70]!r}", bool(banner()) and any(" 409" in a for a in api)))
    # Details: comment, move
    p.locator(".card", has_text="Write docs").locator("button:text-is('Details')").click(); W()
    p.fill("textarea[placeholder='Add a comment…']", "Repro on 17.2"); p.click("button:text-is('Add comment')"); W()
    out.append(("comment shown", p.get_by_text("Repro on 17.2").count() >= 1))
    p.locator("button:text-is('Close')").last.click(); W()
    p.fill("input[placeholder='Search title or description…']", "safari"); p.press("input[placeholder='Search title or description…']", "Enter"); W()
    out.append(("search by description", p.locator(".card").count() == 1))
    p.fill("input[placeholder='Search title or description…']", ""); p.press("input[placeholder='Search title or description…']", "Enter"); W()
    p.click("button.danger:text-is('Delete')"); W()
    out.append((f"delete project with open issues: refused, error shown {banner()[:70]!r}", bool(banner()) and p.locator(".card").count() == 3))
    p.screenshot(path=SHOT, full_page=True)
    b.close()
for k, v in out: print(("PASS " if v else "FAIL ") + k)
print("state-changing requests:", api)
print("console errors (besides the expected 409s):", errs or "none")
