"""Drive run 2's issue-tracker board (served by the unpacked bundle) in Chromium."""
import sys
from playwright.sync_api import sync_playwright
BASE = sys.argv[1]; SHOT = sys.argv[2]
with sync_playwright() as pw:
    b = pw.chromium.launch(); p = b.new_page(viewport={"width": 1300, "height": 900})
    errs = []; p.on("pageerror", lambda e: errs.append(str(e)))
    p.on("console", lambda m: m.type == "error" and errs.append(m.text))
    p.on("dialog", lambda d: d.accept())
    if len(sys.argv) > 3: p.route(BASE, lambda r: r.fulfill(path=sys.argv[3], content_type="text/html"))
    p.goto(BASE); p.wait_for_timeout(800)
    p.fill("input[placeholder='new project name']", "Alpha"); p.click("text=Create project"); p.wait_for_timeout(700)
    print("projects:", p.locator("header select option").all_inner_texts())
    for t, pr, d in [("Login bug", "high", "Fails on Firefox"), ("Write docs", "low", "User guide")]:
        p.click("button:text-is('+ new issue in open')"); p.wait_for_timeout(300)
        box = p.locator(".modal .box")
        box.locator("input").first.fill(t); box.locator("textarea").fill(d); box.locator("select").select_option(pr)
        box.locator("button:text-is('Create')").click(); p.wait_for_timeout(700)
    cols = lambda: {c.locator("h2").inner_text(): c.locator(".card .title").all_inner_texts() for c in p.locator(".col").all()}
    print("board:", cols(), "|", p.locator(".statline").inner_text())
    p.click(".card:has-text('Login bug')"); p.wait_for_timeout(500)
    print("move buttons from open:", p.locator(".modal button:has-text('→')").all_inner_texts())
    p.click(".modal button:has-text('→ in progress')"); p.wait_for_timeout(700)
    print("detail status:", p.locator(".modal .id").first.inner_text(), "| buttons now:", p.locator(".modal button:has-text('→')").all_inner_texts())
    p.locator(".modal textarea").fill("Repro on Firefox 151"); p.click(".modal button:text-is('Comment')"); p.wait_for_timeout(600)
    print("comments:", p.locator(".modal .comment").all_inner_texts())
    p.click(".modal button:text-is('Close')"); p.wait_for_timeout(500)
    print("board:", cols(), "|", p.locator(".statline").inner_text())
    p.screenshot(path=SHOT)
    p.fill("input[placeholder='search title or description…']", "guide"); p.wait_for_timeout(800)
    print("search 'guide':", cols())
    p.fill("input[placeholder='search title or description…']", ""); p.wait_for_timeout(500)
    p.click("text=Delete project"); p.wait_for_timeout(800)
    print("delete project with open issues -> error shown:", p.locator(".err").all_inner_texts(), "| projects:", p.locator("header select option").all_inner_texts())
    print("page errors:", errs)
    b.close()
