"""Drive run 1's issue-tracker board (served by the unpacked bundle) in Chromium."""
import sys
from playwright.sync_api import sync_playwright
BASE = sys.argv[1]; SHOT = sys.argv[2]
with sync_playwright() as pw:
    b = pw.chromium.launch(); p = b.new_page(viewport={"width": 1300, "height": 900})
    errs = []; p.on("pageerror", lambda e: errs.append(str(e)))
    p.on("console", lambda m: m.type == "error" and errs.append(m.text))
    p.goto(BASE); p.wait_for_timeout(800)
    p.fill("input[placeholder='new project name']", "Alpha"); p.click("text=+ New project"); p.wait_for_timeout(600)
    print("projects:", p.locator("header select option").all_inner_texts())
    for t, pr, d in [("Login bug", "high", "Fails on Firefox"), ("Write docs", "low", "User guide")]:
        p.fill("input[placeholder='title (required)']", t); p.select_option(".newissue select", pr)
        p.fill("textarea[placeholder='description']", d); p.click(".newissue button.primary"); p.wait_for_timeout(600)
    cols = lambda: {c.locator("h2").inner_text(): c.locator(".card .title").all_inner_texts() for c in p.locator(".col").all()}
    print("board:", cols())
    p.click("text=Login bug"); p.wait_for_timeout(500)
    p.select_option(".modal select >> nth=0", "done"); p.wait_for_timeout(700)
    print("illegal open->done, error shown:", p.locator(".modal .err").all_inner_texts())
    p.select_option(".modal select >> nth=0", "in_progress"); p.wait_for_timeout(700)
    print("after allowed move, error:", p.locator(".modal .err").all_inner_texts())
    p.fill("input[placeholder='add a comment']", "Repro on Firefox 151"); p.click(".modal button:text-is(\"Comment\")"); p.wait_for_timeout(600)
    print("comments:", p.locator(".modal .comment").all_inner_texts())
    p.click(".modal >> text=Close"); p.wait_for_timeout(500)
    print("board:", cols())
    p.screenshot(path=SHOT)
    p.fill("input[placeholder='search title or description']", "guide"); p.wait_for_timeout(800)
    print("search 'guide':", cols())
    print("page errors:", errs)
    b.close()
