"""Extra UI checks for the baseline: drag and drop, the details dialog, rename, edit, paging, filters."""
import json, sys, urllib.request
from playwright.sync_api import sync_playwright
U, SHOT = sys.argv[1].rstrip("/"), sys.argv[2]
def call(method, path, body=None):
    r = urllib.request.Request(U + path, method=method, data=json.dumps(body).encode() if body is not None else None,
                               headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(r) as res: return json.loads(res.read() or b"null")
pid = call("POST", "/api/projects", {"name": "Paging"})["id"]
for k in range(57): call("POST", f"/api/projects/{pid}/issues", {"title": f"Bulk {k:02d}", "priority": ["low", "medium", "high"][k % 3]})
out, errs = [], []
with sync_playwright() as pw:
    b = pw.chromium.launch(); p = b.new_page(viewport={"width": 1400, "height": 1000})
    p.on("console", lambda m: m.type == "error" and "409" not in m.text and errs.append(m.text))
    p.on("pageerror", lambda e: errs.append(str(e)))
    p.on("dialog", lambda d: d.accept("Paging 2") if d.type == "prompt" else d.accept())
    W = lambda: p.wait_for_timeout(700)
    banner = lambda: p.locator("main .error").inner_text() if p.locator("main .error").count() else ""
    col = lambda s: p.locator(".col", has=p.locator("h3", has_text=s))
    p.goto(U + "/"); W()
    p.select_option("header select", label="Paging"); W()
    out.append(("paging: 50 cards on page 1", p.locator(".card").count() == 50))
    out.append(("pager text", "1–50 of 57" in p.locator(".pager").inner_text()))
    p.click("button:has-text('Next')"); W()
    out.append(("page 2 has 7", p.locator(".card").count() == 7))
    p.select_option("select[aria-label='Filter by priority']", "high"); W()
    out.append(("priority filter: 19 high", p.locator(".card").count() == 19 and "19 of 57" in p.locator("[role=search]").inner_text()))
    p.click("button:text-is('Clear filters')"); W()
    p.click("header button:text-is('Rename')"); W()
    out.append(("rename via prompt", p.locator("header select option:checked").inner_text() == "Paging 2"))
    # drag and drop: open -> in progress ok, open -> done refused with the server's reason
    card = p.locator(".card", has_text="Bulk 00")
    card.drag_to(col("In progress")); W()
    out.append(("drag open -> In progress", col("In progress").locator(".card", has_text="Bulk 00").count() == 1))
    p.locator(".card", has_text="Bulk 03").drag_to(col("Done")); W()
    out.append((f"drag open -> Done refused: {banner()[:70]!r}", "can't move from open to done" in banner()
                and col("Open").locator(".card", has_text="Bulk 03").count() == 1))
    # details: edit priority, forbidden move in the status list, comment, delete
    p.locator(".card", has_text="Bulk 03").locator("button:text-is('Details')").click(); W()
    p.select_option(".dialog select >> nth=0", "high"); p.click(".dialog button:text-is('Save')"); W()
    out.append(("edit priority in details", call("GET", "/api/issues/" + p.locator(".dialog h2").inner_text().split("#")[1].split()[0])["priority"] == "high"))
    p.select_option(".dialog select[aria-label='Move to status']", "done"); W()
    out.append((f"forbidden move in details shows the reason in the dialog: {p.locator('.dialog .error').inner_text()[:60]!r}",
                "can't move" in p.locator(".dialog .error").inner_text()
                and p.locator(".dialog select[aria-label='Move to status']").input_value() == "open"))
    p.select_option(".dialog select[aria-label='Move to status']", "in_progress"); W()
    out.append(("allowed move in details", p.locator(".dialog select[aria-label='Move to status']").input_value() == "in_progress"))
    p.click(".dialog button:text-is('Add comment')"); W()
    out.append(("empty comment: message in the dialog", "Write something" in p.locator(".dialog .error").inner_text()))
    p.click(".dialog button:text-is('Delete issue')"); W()
    out.append(("delete issue from details", p.locator(".dialog").count() == 0 and p.locator(".card", has_text="Bulk 03").count() == 0))
    p.keyboard.press("Escape")
    p.screenshot(path=SHOT, full_page=False)
    p.set_viewport_size({"width": 420, "height": 900}); W()
    out.append(("phone width: no horizontal overflow", p.evaluate("() => document.documentElement.scrollWidth <= 420")))
    b.close()
for k, v in out: print(("PASS " if v else "FAIL ") + k)
print("console errors:", errs or "none")
