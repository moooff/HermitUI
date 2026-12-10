"""Drive the downloaded tracker5-r1 bundle like a user, forbidden moves included."""
import sys
from playwright.sync_api import sync_playwright
U, SHOT = sys.argv[1], sys.argv[2]
errs, out, api = [], [], []
with sync_playwright() as pw:
    b = pw.chromium.launch(); p = b.new_page(viewport={"width": 1400, "height": 1000})
    p.on("console", lambda m: m.type == "error" and errs.append(m.text))
    p.on("pageerror", lambda e: errs.append(f"pageerror: {e}"))
    p.on("response", lambda r: "/api/" in r.url and r.request.method in ("PATCH", "PUT", "POST") and api.append(f"{r.request.method} {r.url.split('/api')[1]} {r.status}"))
    W = lambda: p.wait_for_timeout(900)
    col = lambda c: p.locator(f".column.{c} .card")
    p.goto(U); W()
    p.fill("input[placeholder='New project name']", "Alpha"); p.click("button:text-is('Create project')"); W()
    out.append(("project created and selected", p.locator(".column.open").count() == 1))
    for t, d in (("Login bug", "Fails on Safari"), ("Write docs", ""), ("Fix CSS", "")):
        p.fill("input[placeholder='Title (required)']", t); p.fill("textarea[placeholder='Description (optional)']", d); p.click("button:text-is('Add issue')"); W()
    out.append(("3 open cards", col("open").count() == 3))
    col("open").filter(has_text="Login bug").locator("button:text-is('Start')").click(); W()
    col("in_progress").filter(has_text="Login bug").locator("button:text-is('Done')").click(); W()
    out.append(("Start, then Done: card in Done", col("done").filter(has_text="Login bug").count() == 1))
    # Forbidden: done -> open, from the details
    col("done").filter(has_text="Login bug").locator(".title").click(); W()
    p.click("button:text-is('Open'):not([disabled])"); W()
    banner = p.locator(".error").inner_text() if p.locator(".error").count() else ""
    out.append((f"done -> open refused, server error shown: {banner.strip()[:80]!r}", bool(banner.strip()) and col("done").filter(has_text="Login bug").count() == 1))
    p.click("button.close"); W()
    # Forbidden: open -> done, from the details
    col("open").filter(has_text="Write docs").locator(".title").click(); W()
    p.click("button:text-is('Done'):not([disabled])"); W()
    banner = p.locator(".error").inner_text() if p.locator(".error").count() else ""
    out.append((f"open -> done refused, error shown: {banner.strip()[:80]!r}", bool(banner.strip()) and col("open").filter(has_text="Write docs").count() == 1))
    # Allowed from the details: open -> in progress
    p.click("button:text-is('In progress'):not([disabled])"); W()
    out.append(("details: open -> in progress works", col("in_progress").filter(has_text="Write docs").count() == 1))
    p.fill("input[placeholder='Your name']", "Alex"); p.fill("textarea[placeholder='Add a comment…']", "Repro on 17.2"); p.click("button:text-is('Add comment')"); W()
    out.append(("comment shown", p.get_by_text("Repro on 17.2").count() >= 1))
    p.click("button.close"); W()
    p.fill("input[placeholder='Search title or description…']", "safari"); p.wait_for_timeout(1500)
    out.append(("search by description", p.locator(".card").count() == 1))
    p.fill("input[placeholder='Search title or description…']", ""); p.wait_for_timeout(1500)
    p.locator("select").filter(has_text="All priorities").select_option(index=0); W()
    p.locator("select").filter(has=p.locator("option", has_text="/ page")).select_option(index=0); W()
    p.screenshot(path=SHOT, full_page=True)
    b.close()
for k, v in out: print(("PASS " if v else "FAIL ") + k)
print("state-changing requests:", api)
print("console errors:", errs or "none")
