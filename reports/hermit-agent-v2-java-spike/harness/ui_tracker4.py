"""Drive the downloaded tracker4-r1 bundle in Chromium like a user; collect console errors."""
import sys
from playwright.sync_api import sync_playwright
U = sys.argv[1]
errs, out = [], []
with sync_playwright() as pw:
    b = pw.chromium.launch(); p = b.new_page()
    p.on("console", lambda m: m.type in ("error", "warning") and errs.append(f"{m.type}: {m.text}"))
    p.on("pageerror", lambda e: errs.append(f"pageerror: {e}"))
    p.goto(U); p.wait_for_timeout(1500)
    p.fill("input[placeholder='New project name']", "Alpha"); p.click("button:text-is('Create project')"); p.wait_for_timeout(1200)
    out.append(("project in select", p.locator("select option:text-is('Alpha')").count() == 1))
    p.fill("input[placeholder='Title (required)']", "Login bug"); p.fill("textarea[placeholder='Description']", "Fails on Safari")
    p.click("button:text-is('Add issue')"); p.wait_for_timeout(1200)
    p.fill("input[placeholder='Title (required)']", "Write docs"); p.click("button:text-is('Add issue')"); p.wait_for_timeout(1200)
    out.append(("2 cards", p.locator(".card").count() == 2))
    p.click("button:text-is('Add issue')"); p.wait_for_timeout(1000)   # empty title -> server 400 shown?
    body = p.inner_text("body"); out.append(("empty title shows an error", "title" in body.lower() and ("required" in body.lower() or "error" in body.lower())))
    card = p.locator(".card:has-text('Login bug')")
    card.locator("button").first.click(); p.wait_for_timeout(1200)   # open -> in progress
    out.append(("moved to in progress", p.locator(".col").nth(1).locator(".card:has-text('Login bug')").count() == 1))
    p.locator(".card:has-text('Write docs')").locator("button").first.click(); p.wait_for_timeout(1000)
    # done is not allowed from open: there should be no direct "Done" button on an open card
    p.locator(".card:has-text('Login bug')").click(); p.wait_for_timeout(1200)
    p.fill("input[placeholder='Add a comment…']", "Repro on 17.2"); p.click("button:text-is('Comment')"); p.wait_for_timeout(1200)
    out.append(("comment shown", p.locator(".comment:has-text('Repro on 17.2')").count() == 1))
    p.click("button.ghost:text-is('Close')"); p.wait_for_timeout(500)
    p.fill("input[placeholder='Search title or description…']", "safari"); p.wait_for_timeout(1500)
    out.append(("search finds by description", p.locator(".card").count() == 1 and p.locator(".card:has-text('Login bug')").count() == 1))
    p.fill("input[placeholder='Search title or description…']", ""); p.wait_for_timeout(1500)
    p.select_option("select:has(option:text-is('High')) >> nth=0", index=0) if False else None
    p.screenshot(path=sys.argv[2], full_page=True)
    b.close()
for k, v in out: print(("PASS " if v else "FAIL ") + k)
print("console errors/warnings:", errs or "none")
