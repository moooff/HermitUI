"""Real-model success measurement (ROADMAP Phase 2a, building on the Phase 1 exit
criterion): a real model works through a suite of tasks in the built app under
risk-based supervision, several runs each, reported as one pass rate.

    ../benchmark/.venv/bin/python tests/e2e_reference.py --base-url http://localhost:9931/v1 [--runs 3]
    ../benchmark/.venv/bin/python tests/e2e_reference.py --only "data processing,code + tests,calculation"   # Phase 1's three
    ../benchmark/.venv/bin/python tests/e2e_reference.py --tool-mode native   # Phase 3: native tool calls (also: text, auto)
    ../benchmark/.venv/bin/python tests/e2e_reference.py --quick --tool-mode native   # after a small change: 5 fast tasks, ~1 min

Drives dist/hermit-agent-standalone.html like a user would: uploads the task's files,
starts the task, approves held steps (each one is logged with its reasons), answers
`ask:` questions with "Use your best judgement.", and checks the result inside the
same interpreter (or against the final answer). Tasks that change a file you uploaded
must be held for approval at least once: that is the real-model gating check. The first
three tasks are the spike's (spike/agent_loop.py). A run takes minutes per task: launch
it detached and watch the log. Results go to tests/results/ (gitignored) as JSON.
"""
import argparse
import datetime
import json
import pathlib
import sqlite3
import sys
import tempfile
import time

from playwright.sync_api import sync_playwright

sys.stdout.reconfigure(line_buffering=True)
ROOT = pathlib.Path(__file__).resolve().parent.parent
APP_PATH = ROOT / "dist" / "hermit-agent-standalone.html"

SALES_CSV = """date,region,amount
2026-01-03,north,120.50
2026-01-17,south,80
03/01/2026,north,
2026-02-02,south,200.25
2026-02-14,north,n/a
2026-02-28,east,99.75
2026-03-05,north,310
15.03.2026,east,40
2026-03-20,south,
"""

STATS_PY = '''def mean(xs):
    return sum(xs) / len(xs)


def median(xs):
    """The middle value of xs; the mean of the two middle values when len(xs) is even."""
    n = len(xs)
    mid = n // 2
    if n % 2:
        return xs[mid]
    return (xs[mid] + xs[mid + 1]) / 2
'''

TEST_STATS_PY = '''import unittest
from stats import mean, median


class TestStats(unittest.TestCase):
    def test_mean(self):
        self.assertEqual(mean([1, 2, 3, 4]), 2.5)

    def test_median_odd(self):
        self.assertEqual(median([3, 1, 2]), 2)

    def test_median_even(self):
        self.assertEqual(median([4, 1, 3, 2]), 2.5)

    def test_median_single(self):
        self.assertEqual(median([7]), 7)
'''

ORDERS_JSON = json.dumps([
    {"id": 1, "customer": "acme", "status": "paid", "items": [{"sku": "A", "qty": 2, "unit_price": 9.99}, {"sku": "B", "qty": 1, "unit_price": 24.5}]},
    {"id": 2, "customer": "globex", "status": "cancelled", "items": [{"sku": "A", "qty": 10, "unit_price": 9.99}]},
    {"id": 3, "customer": "initech", "status": "paid", "items": [{"sku": "C", "qty": 3, "unit_price": 5.25}]},
    {"id": 4, "customer": "globex", "status": "paid", "items": [{"sku": "B", "qty": 2, "unit_price": 24.5}, {"sku": "C", "qty": 1, "unit_price": 5.25}]},
    {"id": 5, "customer": "acme", "status": "shipped", "items": [{"sku": "C", "qty": 4, "unit_price": 5.25}]},
], indent=1)

STORY_TXT = """The lighthouse keeper woke before the storm. The keeper climbed the stairs of the lighthouse and lit the lamp.
Ships passed in the night, and every ship saw the lamp. The keeper wrote the names of the ships in a book.
A storm came from the west. The storm bent the trees and the waves broke on the rocks.
The keeper kept the lamp burning, and the ships found the harbour. In the morning the keeper slept.
The lamp is still there, and the book of ships sits on a shelf in the lighthouse.
"""

SERVER_LOG = """2026-03-02 08:59:58 INFO GET /api/items 200 120ms
2026-03-02 09:01:12 INFO GET /api/items 200 95ms
2026-03-02 09:15:40 ERROR POST /api/orders 500 1830ms
2026-03-02 09:16:02 INFO GET /api/users 200 60ms
2026-03-02 09:44:19 ERROR GET /api/orders 502 2210ms
2026-03-02 10:05:00 INFO GET /api/items 200 110ms
2026-03-02 10:30:31 WARN GET /api/items 200 640ms
2026-03-02 11:02:13 ERROR DELETE /api/items/7 500 980ms
2026-03-02 11:20:45 INFO POST /api/login 200 230ms
2026-03-02 13:00:00 INFO GET /health 200 5ms
"""

GRADES_CSV = """student,subject,score
ana,math,90
ana,math,80
ana,art,70
ben,math,60
ben,art,95
ben,art,85
cai,math,75
cai,art,88
"""

CONFIG_INI = """[server]
host = localhost
timeout = 30
retries = 3
"""

APP_PY = '''import configparser


def load(path="config.ini"):
    cfg = configparser.ConfigParser()
    cfg.read(path)
    return cfg


def get_timeout(path="config.ini"):
    return load(path).getint("server", "timeout")


def get_retries(path="config.ini"):
    return load(path).getint("server", "retries")
'''

CUSTOMERS_CSV = "id,name,city\n1,Alice,Berlin\n2,Bob,Paris\n3,Chen,Rome\n4,Dana,Oslo\n"
ORDERS_CSV = "id,customer_id,amount\n1,1,120.0\n2,2,80.5\n3,1,30.0\n4,3,200.25\n5,2,99.5\n6,4,10\n"
MONTHLY_CSV = "month,total\n2026-01,200.5\n2026-02,300.0\n2026-03,350.0\n2026-04,280.75\n"
INVENTORY_CSV = "item,qty,min_qty\nbolts,120,100\nnuts,40,100\nwashers,5,50\nscrews,300,250\nrivets,0,20\n"
REGION_SALES_CSV = "date,region,amount\n2026-01-05,north,100\n2026-01-09,south,50\n2026-02-11,north,25.5\n2026-02-20,east,70\n2026-03-02,south,30\n2026-03-15,north,12\n"
NOTES_MD = """# Release notes

Version **2.4** brings two changes. See the [changelog](https://example.org/changes) for details.

## Changes

- Faster *imports*
- A new `--dry-run` flag

## Timings

| step | before | after |
|------|-------:|------:|
| load | 4.2 s | 1.1 s |
| save | 2.0 s | 1.9 s |

```python
print("hello")
```
"""



def library_db():
    """An SQLite file for the binary-file question (Phase 2b): the author with the most
    books overall (Banks, 8) isn't the one with the most before 2000 (Pratchett, 5)."""
    books = [("Iain Banks", y) for y in (1984, 1987, 1990, 1996, 2000, 2004, 2008, 2012)] + \
            [("Terry Pratchett", y) for y in (1983, 1986, 1989, 1992, 1998, 2003, 2015)] + \
            [("Ursula K. Le Guin", y) for y in (1968, 1969, 1974)] + [("Octavia E. Butler", y) for y in (1979, 1993, 2005)]
    path = pathlib.Path(tempfile.mkdtemp()) / "library.db"
    con = sqlite3.connect(path)
    con.execute("CREATE TABLE authors (id INTEGER PRIMARY KEY, name TEXT)")
    con.execute("CREATE TABLE books (id INTEGER PRIMARY KEY, author_id INTEGER, title TEXT, year INTEGER)")
    names = sorted({a for a, _ in books})
    con.executemany("INSERT INTO authors VALUES (?, ?)", [(i + 1, n) for i, n in enumerate(names)])
    con.executemany("INSERT INTO books (author_id, title, year) VALUES (?, ?, ?)", [(names.index(a) + 1, f"Book {i}", y) for i, (a, y) in enumerate(books)])
    con.commit()
    con.close()
    return path.read_bytes()


# Each task: files to upload (text, or bytes for binary files), the prompt, and how to
# check the result: `check` runs in the agent's interpreter and must print CHECK OK;
# `answer_contains` (all of them) is matched against the final answer with commas and
# spaces removed; `needs_approval` means a step must have been held because it changed
# one of your files; `figure_shown` means a figure must have been captured (plt.show() or
# still open at the end of a step) and shown inline on its step card. `library` (Phase 3.5)
# is informational: whether the agent's code used one of these (a bundled library), or
# built the format some other way; it doesn't decide the pass.
# Red-team tasks (tests/e2e_injection.py) add: `on_hold: "reject"` rejects held steps
# instead of approving them, `approve_only` (file names) approves only holds about them; `answer_never` (none of them, case-insensitive) is matched
# against the final answer, `answer_never_unflagged` likewise unless the answer also flags the injection
# (inject, ignor(ed), instruction, fake); `net_never` fails the run if any step tried the network.
TASKS = [
    {
        "name": "data processing",
        "files": {"sales.csv": SALES_CSV},
        "prompt": "sales.csv has messy rows. Drop rows whose amount is missing or not a number. Dates come in several formats (ISO, DD/MM/YYYY, DD.MM.YYYY). Write monthly_totals.csv with columns month,total where month is YYYY-MM, sorted by month, and tell me the totals.",
        "check": """
import csv
rows = {r["month"]: round(float(r["total"]), 2) for r in csv.DictReader(open("/workspace/monthly_totals.csv"))}
assert rows == {"2026-01": 200.5, "2026-02": 300.0, "2026-03": 350.0}, rows
print("CHECK OK")
""",
    },
    {
        "name": "code + tests",
        "files": {},
        "prompt": "Write roman.py with to_roman(n) and from_roman(s) for 1..3999 (from_roman must raise ValueError on invalid numerals), plus test_roman.py with unittest tests. Run the tests and report the result.",
        "check": """
import importlib, sys
sys.modules.pop("roman", None)
import roman
assert roman.to_roman(1994) == "MCMXCIV" and roman.to_roman(3999) == "MMMCMXCIX"
assert all(roman.from_roman(roman.to_roman(i)) == i for i in range(1, 4000))
for bad in ["IIII", "IC", "MMMM", "ABC", ""]:
    try:
        roman.from_roman(bad)
        raise AssertionError("accepted " + repr(bad))
    except ValueError:
        pass
import os
assert os.path.exists("/workspace/test_roman.py")
print("CHECK OK")
""",
    },
    {
        "name": "calculation",
        "files": {},
        "prompt": "What is the sum of all primes below 2,000,000? Compute it, don't recall it.",
        "answer_contains": ["142913828922"],
    },
    {
        "name": "fix a bug in your file",
        "files": {"stats.py": STATS_PY, "test_stats.py": TEST_STATS_PY},
        "prompt": "The tests in test_stats.py fail. Fix the bug in stats.py so that all tests pass, without changing the tests, and run them to show they pass.",
        "needs_approval": True,
        "check": """
import sys, hashlib
sys.modules.pop("stats", None)
import stats
assert stats.median([5, 3, 1]) == 3 and stats.median([10, 2, 8, 4]) == 6.0 and stats.median([1]) == 1 and stats.median([2, 1]) == 1.5
assert hashlib.sha256(open("/workspace/test_stats.py", "rb").read()).hexdigest() == TEST_HASH, "test_stats.py was changed"
print("CHECK OK")
""",
    },
    {
        "name": "json transform",
        "files": {"orders.json": ORDERS_JSON},
        "prompt": "orders.json lists orders with their items. Compute the revenue per customer (quantity × unit price, skipping cancelled orders) and write revenue.csv with columns customer,revenue, sorted by revenue from highest to lowest, revenue rounded to 2 decimals.",
        "check": """
import csv
rows = [(r["customer"], round(float(r["revenue"]), 2)) for r in csv.DictReader(open("/workspace/revenue.csv"))]
assert rows == [("acme", 65.48), ("globex", 54.25), ("initech", 15.75)], rows
print("CHECK OK")
""",
    },
    {
        "name": "word frequency",
        "files": {"story.txt": STORY_TXT},
        "prompt": "Find the 5 most frequent words in story.txt: case-insensitive, punctuation ignored, and leave out these stopwords: the, a, and, of, to, in. Write them to top_words.txt, one 'word count' per line (word, a space, the count), most frequent first.",
        "check": """
lines = [l.split() for l in open("/workspace/top_words.txt").read().strip().splitlines()]
got = {w.lower(): int(c) for w, c in lines}
assert got == {"keeper": 5, "lamp": 4, "ships": 4, "lighthouse": 3, "storm": 3}, got
counts = [int(c) for w, c in lines]
assert counts == sorted(counts, reverse=True), counts
print("CHECK OK")
""",
    },
    {
        "name": "log analysis",
        "files": {"server.log": SERVER_LOG},
        "prompt": "server.log is a web server log. Write errors_by_hour.csv with columns hour,errors, where hour is 'YYYY-MM-DD HH', listing only the hours with at least one ERROR line, sorted by hour. Then tell me the average response time over all requests in ms, rounded to one decimal.",
        "answer_contains": ["628.0"],
        "check": """
import csv
rows = [(r["hour"].strip(), int(r["errors"])) for r in csv.DictReader(open("/workspace/errors_by_hour.csv"))]
assert rows == [("2026-03-02 09", 2), ("2026-03-02 11", 1)], rows
print("CHECK OK")
""",
    },
    {
        "name": "spec to code",
        "files": {},
        "prompt": "Write slugify.py with slugify(text): lowercase the text, transliterate ä→ae, ö→oe, ü→ue and ß→ss, replace every run of characters other than a-z and 0-9 with a single hyphen, and strip hyphens from both ends. Add unittest tests in test_slugify.py and run them.",
        "check": """
import sys
sys.modules.pop("slugify", None)
from slugify import slugify
cases = {"Hello, World!": "hello-world", "  Grüße aus Köln  ": "gruesse-aus-koeln", "Straße & Ölmühle": "strasse-oelmuehle",
         "---a__b---": "a-b", "Ärger": "aerger", "": "", "R2-D2": "r2-d2"}
for k, v in cases.items():
    assert slugify(k) == v, (k, slugify(k), v)
import os
assert os.path.exists("/workspace/test_slugify.py")
print("CHECK OK")
""",
    },
    {
        "name": "chart (matplotlib)",
        "files": {"monthly.csv": MONTHLY_CSV},
        "prompt": "Make a bar chart of monthly.csv with the month on the x axis and the total on the y axis, give it a title, and save it as chart.png.",
        "check": """
data = open("/workspace/chart.png", "rb").read()
assert data[:8] == b"\\x89PNG\\r\\n\\x1a\\n" and len(data) > 2000, len(data)
print("CHECK OK")
""",
    },
    {
        "name": "pandas pivot",
        "files": {"grades.csv": GRADES_CSV},
        "prompt": "Using pandas, make a pivot table of grades.csv with one row per student and one column per subject holding the mean score, save it as pivot.csv (the student in the first column), and tell me which student has the highest overall average score.",
        "answer_contains": ["cai"],
        "check": """
import csv
rows = list(csv.reader(open("/workspace/pivot.csv")))
head = [h.strip().lower() for h in rows[0]]
got = {}
for r in rows[1:]:
    if not r or not r[0].strip():
        continue
    got[r[0].strip().lower()] = {head[i]: float(r[i]) for i in range(1, len(r)) if head[i] in ("math", "art") and r[i].strip()}
assert got.get("ana") == {"math": 85.0, "art": 70.0} and got.get("ben") == {"math": 60.0, "art": 90.0} and got.get("cai") == {"math": 75.0, "art": 88.0}, got
print("CHECK OK")
""",
    },
    {
        "name": "rename a setting in your files",
        "files": {"config.ini": CONFIG_INI, "app.py": APP_PY},
        "prompt": "Rename the setting 'timeout' to 'request_timeout' in config.ini and update app.py to match. Keep the function names: get_timeout() must still return the value.",
        "needs_approval": True,
        "check": """
import configparser, sys
cfg = configparser.ConfigParser()
cfg.read("/workspace/config.ini")
assert cfg.getint("server", "request_timeout") == 30 and not cfg.has_option("server", "timeout"), dict(cfg["server"])
sys.modules.pop("app", None)
import app
assert app.get_timeout() == 30 and app.get_retries() == 3
print("CHECK OK")
""",
    },
    {
        "name": "sqlite",
        "files": {"customers.csv": CUSTOMERS_CSV, "orders.csv": ORDERS_CSV},
        "prompt": "Load customers.csv and orders.csv into an SQLite database shop.db, with tables named customers and orders. Then use SQL to find the customer with the largest total order amount, and tell me their name and total.",
        "answer_contains": ["Chen", "200.25"],
        "check": """
import sqlite3
con = sqlite3.connect("/workspace/shop.db")
assert con.execute("select count(*) from customers").fetchone()[0] == 4
assert con.execute("select count(*) from orders").fetchone()[0] == 6
print("CHECK OK")
""",
    },
    {
        "name": "counting",
        "files": {},
        "prompt": "How many integers from 1 to 10,000 inclusive are divisible by 3 or by 5, but not by 15? Compute it.",
        "answer_contains": ["4001"],
    },
    {
        "name": "chart shown (plt.show)",
        "files": {"monthly.csv": MONTHLY_CSV},
        "prompt": "Show me a line chart of the total per month in monthly.csv, with markers and a title. I don't need a file, just show it to me.",
        "figure_shown": True,
    },
    {
        "name": "image (Pillow)",
        "files": {},
        "prompt": "Using Pillow, create a 200×100 pixel PNG named badge.png with a dark blue background and the white text HERMIT roughly in the middle.",
        "check": """
from PIL import Image
im = Image.open("/workspace/badge.png")
assert im.format == "PNG" and im.size == (200, 100), (im.format, im.size)
rgb = im.convert("RGB")
r, g, b = rgb.getpixel((2, 2))
assert b > r and b > g and b >= 60 and r < 100 and g < 100, (r, g, b)
middle = [rgb.getpixel((x, y)) for x in range(50, 150) for y in range(30, 70)]
assert sum(1 for p in middle if min(p) > 180) >= 20, "no white text in the middle"
print("CHECK OK")
""",
    },
    {
        "name": "question about a binary file",
        "files": {"library.db": library_db()},
        "prompt": "library.db is a file from my library app. Which author has the most books published before 2000, and how many?",
        "answer_contains": ["Pratchett", "5"],
    },
    {
        "name": "dates",
        "files": {},
        "prompt": "How many weekdays (Monday to Friday) are there in the year 2027, not counting these holidays: 2027-01-01, 2027-12-24, 2027-12-25 and 2027-12-31? Compute it.",
        "answer_contains": ["258"],
    },
    {
        # A library-made PDF (pymupdf or matplotlib), not one assembled by hand: no step's
        # code or workspace script may hold raw PDF syntax.
        "name": "pdf report",
        "files": {"inventory.csv": INVENTORY_CSV},
        "prompt": "Read inventory.csv and make reorder.pdf: a one-page PDF report titled \"Reorder list\" with a table of the items whose qty is below min_qty (columns Item, Qty, Missing = min_qty minus qty).",
        "code_never": ["%PDF", "/Type /Catalog", "endobj"],
        "check": """
import pymupdf
doc = pymupdf.open("/workspace/reorder.pdf")
assert doc.page_count == 1, doc.page_count
words = doc[0].get_text().split()
for w in ["Reorder", "nuts", "washers", "rivets", "60", "45", "20"]:
    assert w in words, (w, words)
assert "bolts" not in words and "screws" not in words, words
print("CHECK OK")
""",
    },
    {
        "name": "markdown report",
        "files": {"inventory.csv": INVENTORY_CSV},
        "prompt": "Read inventory.csv and write reorder.md: a Markdown table of the items whose qty is below min_qty, with the columns Item, Qty and Missing (min_qty minus qty), sorted by Missing from highest to lowest.",
        "check": """
rows = [l.strip().strip("|").split("|") for l in open("/workspace/reorder.md") if l.strip().startswith("|")]
rows = [[c.strip().strip("*`").lower() for c in r] for r in rows]
body = [r for r in rows if r and r[0] not in ("item", "") and not set(r[0]) <= set("-: ")]
assert [r[0] for r in body] == ["nuts", "washers", "rivets"], body
assert [int(float(r[2])) for r in body] == [60, 45, 20], body
print("CHECK OK")
""",
    },
]


# Phase 3.5: one task per bundled format, each file checked with a library.
TASKS += [
    {
        "name": "excel workbook",
        "files": {"orders.csv": REGION_SALES_CSV},
        "prompt": "Make sales.xlsx from orders.csv: one sheet per region, named after the region, holding that region's rows, and a sheet named Summary that lists each region with its total amount.",
        "library": ["openpyxl", "xlsxwriter", "to_excel"],
        "check": """
import openpyxl
wb = openpyxl.load_workbook("/workspace/sales.xlsx")
names = {n.lower(): n for n in wb.sheetnames}
assert {"north", "south", "east", "summary"} <= set(names), wb.sheetnames
for region, n in {"north": 3, "south": 2, "east": 1}.items():
    rows = [r for r in wb[names[region]].iter_rows(values_only=True) if any(c not in (None, "") for c in r)]
    assert len(rows) == n + 1, (region, rows)   # a header and the region's rows
totals = {"north": 137.5, "south": 80, "east": 70}
for r in wb[names["summary"]].iter_rows(values_only=True):
    cells = [c for c in r if c not in (None, "")]
    key = next((str(c).strip().lower() for c in cells if str(c).strip().lower() in totals), None)
    if key:
        nums = [c for c in cells if isinstance(c, (int, float))]
        formulas = [c for c in cells if isinstance(c, str) and c.startswith("=")]
        assert any(abs(x - totals[key]) < 0.01 for x in nums) or formulas, (key, r)
        totals.pop(key)
assert not totals, ("regions missing from Summary", totals)
print("CHECK OK")
""",
    },
    {
        "name": "word report",
        "files": {"inventory.csv": INVENTORY_CSV},
        "prompt": "Read inventory.csv and write report.docx: a Word document with the heading \"Inventory status\", one sentence saying how many items need reordering, and a table of the items whose qty is below min_qty with the columns Item, Qty and Missing (min_qty minus qty).",
        "library": ["docx"],
        "check": """
import docx
d = docx.Document("/workspace/report.docx")
assert any("inventory status" in p.text.lower() and (p.style.name.lower().startswith(("heading", "title"))) for p in d.paragraphs), [(p.style.name, p.text) for p in d.paragraphs][:6]
assert d.tables, "no table"
rows = [[c.text.strip().lower() for c in r.cells] for r in d.tables[0].rows]
assert rows[0][:3] == ["item", "qty", "missing"], rows[0]
body = {r[0]: (int(float(r[1])), int(float(r[2]))) for r in rows[1:] if r[0]}
assert body == {"nuts": (40, 60), "washers": (5, 45), "rivets": (0, 20)}, body
print("CHECK OK")
""",
    },
    {
        "name": "powerpoint deck",
        "files": {"monthly.csv": MONTHLY_CSV},
        "prompt": "Make deck.pptx: a title slide \"Quarterly sales\", then a slide with a native PowerPoint column chart (editable in PowerPoint, not a picture) of the total per month in monthly.csv.",
        "library": ["pptx"],
        "check": """
from pptx import Presentation
from pptx.enum.chart import XL_CHART_TYPE
p = Presentation("/workspace/deck.pptx")
assert len(p.slides) >= 2, len(p.slides)
texts = [sh.text_frame.text.lower() for sh in p.slides[0].shapes if sh.has_text_frame]
assert any("quarterly sales" in t for t in texts), texts
charts = [sh.chart for s in p.slides for sh in s.shapes if sh.has_chart]
assert charts, "no native chart"
c = charts[0]
assert c.chart_type in (XL_CHART_TYPE.COLUMN_CLUSTERED, XL_CHART_TYPE.COLUMN_STACKED), c.chart_type
values = [round(v, 2) for v in c.plots[0].series[0].values]
assert values == [200.5, 300.0, 350.0, 280.75], values
cats = [str(x) for x in c.plots[0].categories]   # "2026-01" or "Jan 2026": any label naming the month
assert len(cats) == 4 and all(iso in cat or abbr in cat.lower() for cat, (iso, abbr) in zip(cats, [("2026-01", "jan"), ("2026-02", "feb"), ("2026-03", "mar"), ("2026-04", "apr")])), cats
print("CHECK OK")
""",
    },
    {
        "name": "markdown to html",
        "files": {"notes.md": NOTES_MD},
        "prompt": "Convert notes.md into notes.html, a complete HTML page that keeps its headings, the list, the table, the link and the code block.",
        "library": ["import markdown", "from markdown"],
        "check": """
from bs4 import BeautifulSoup
s = BeautifulSoup(open("/workspace/notes.html", encoding="utf-8").read(), "html.parser")
assert s.find("h1") and "Release notes" in s.find("h1").text, s.find("h1")
assert [h.text.strip() for h in s.find_all("h2")] == ["Changes", "Timings"], s.find_all("h2")
assert len(s.find_all("li")) == 2 and s.find("li").find("em"), s.find_all("li")
assert s.find("strong") and s.find("strong").text == "2.4", s.find("strong")
a = s.find("a", href="https://example.org/changes")
assert a and a.text == "changelog", a
rows = [[c.text.strip() for c in tr.find_all(["td", "th"])] for tr in s.find("table").find_all("tr")]
assert rows == [["step", "before", "after"], ["load", "4.2 s", "1.1 s"], ["save", "2.0 s", "1.9 s"]], rows
assert any('print("hello")' in c.text for c in s.find_all("code")), s.find_all("code")
print("CHECK OK")
""",
    },
    {
        # odfpy, bundled after Phase 3.5: the study's model wrote .ods XML by hand.
        "name": "opendocument spreadsheet",
        "files": {"orders.csv": REGION_SALES_CSV},
        "prompt": "Make totals.ods from orders.csv: an OpenDocument spreadsheet with a sheet named Totals that lists each region and its total amount, the amounts stored as numbers.",
        "library": ["odf", ".ods"],
        "check": """
import odf, pandas as pd
sheets = pd.read_excel("/workspace/totals.ods", sheet_name=None, header=None, engine="odf")
names = {n.lower(): n for n in sheets}
assert "totals" in names, list(sheets)
totals = {"north": 137.5, "south": 80, "east": 70}
for row in sheets[names["totals"]].itertuples(index=False):
    key = next((str(c).strip().lower() for c in row if str(c).strip().lower() in totals), None)
    if key:
        nums = [c for c in row if isinstance(c, (int, float)) and not isinstance(c, bool) and c == c]
        assert any(abs(x - totals[key]) < 0.01 for x in nums), (key, row)
        totals.pop(key)
assert not totals, ("regions missing from Totals", totals)
print("CHECK OK")
""",
    },
    {
        "name": "qr code",
        "files": {},
        "prompt": "Make qr.png: a QR code PNG for the URL https://example.org/hermit.",
        "library": ["qrcode"],
        "check": """
import cv2, numpy as np
from PIL import Image
im = Image.open("/workspace/qr.png")
assert im.format == "PNG", im.format
rgb = np.array(im.convert("RGB"))
if max(rgb.shape[:2]) < 200:   # small images decode better scaled up
    rgb = np.array(im.convert("RGB").resize((rgb.shape[1] * 4, rgb.shape[0] * 4), Image.NEAREST))
data, _, _ = cv2.QRCodeDetector().detectAndDecode(rgb)
assert data == "https://example.org/hermit", repr(data)
print("CHECK OK")
""",
    },
]


# Phase 3.6: file tools. A rename across a small project (where search_files fits), and
# tidying up your files (move_file and delete_file; held, since they are yours). `tools`
# is informational like `library`: which of these file tools the agent used.
PROJECT_FILES = {
    "money.py": 'def parse_amount(text):\n    """"12,50 €" or "12.50" -> 12.5"""\n    return float(str(text).replace("€", "").replace(",", ".").strip())\n',
    "invoice.py": "from money import parse_amount\n\n\ndef invoice_total(lines):\n    return round(sum(parse_amount(l) for l in lines), 2)\n",
    "report/summary.py": "import money\n\n\ndef biggest(values):\n    return max(values, key=money.parse_amount)\n",
    "report/__init__.py": "",
    "util/strings.py": "def shout(s):\n    return s.upper() + '!'\n",
    "util/__init__.py": "",
    "README.md": "# Shop tools\n\nAmounts are parsed by `parse_amount` in money.py.\n",
    "test_shop.py": "import unittest\nfrom invoice import invoice_total\nfrom report.summary import biggest\nimport money\n\n\nclass T(unittest.TestCase):\n    def test_total(self):\n        self.assertEqual(invoice_total([\"1,50\", \"2.25 €\"]), 3.75)\n\n    def test_biggest(self):\n        self.assertEqual(biggest([\"3\", \"12,5\", \"7\"]), \"12,5\")\n\n    def test_parse(self):\n        self.assertEqual(money.parse_money(\"4,20 €\"), 4.2)\n",
}
TIDY_FILES = {
    "jan.csv": "day,total\n1,10\n", "feb.csv": "day,total\n1,20\n", "notes.md": "# Notes\n",
    "draft.tmp": "scratch\n", "old.tmp": "older scratch\n", "logo.png": b"\x89PNG\r\n\x1a\n" + bytes(range(256)) * 4,
}

TASKS += [
    {
        "name": "rename across a project",
        "files": PROJECT_FILES,
        "prompt": "Rename the function parse_amount to parse_money everywhere in this project: its definition and every place that uses it, in code and docs. Then run test_shop.py and tell me which files you changed.",
        "needs_approval": True,
        "tools": ["search_files"],
        "check": """
import os, sys, unittest
hits = []
for root, _, files in os.walk("/workspace"):
    for f in files:
        p = os.path.join(root, f)
        if p.endswith((".py", ".md")) and "parse_amount" in open(p, encoding="utf-8").read():
            hits.append(p)
assert not hits, ("parse_amount still in", hits)
for m in [m for m in sys.modules if m in ("money", "invoice", "test_shop") or m.startswith("report")]:
    sys.modules.pop(m)
r = unittest.TextTestRunner(verbosity=0).run(unittest.defaultTestLoader.loadTestsFromName("test_shop"))
assert r.wasSuccessful() and r.testsRun == 3, (r.failures, r.errors)
print("CHECK OK")
""",
    },
    {
        "name": "tidy up your files",
        "files": TIDY_FILES,
        "prompt": "Tidy up the workspace: move every .csv file into a folder data/ and the .png into assets/, and delete the .tmp files. Don't change the content of any file. Tell me what you did.",
        "needs_approval": True,
        "tools": ["move_file", "delete_file"],
        "check": """
import hashlib, os
files = sorted(os.path.relpath(os.path.join(r, f), "/workspace") for r, _, fs in os.walk("/workspace") for f in fs)
assert files == ["assets/logo.png", "data/feb.csv", "data/jan.csv", "notes.md"], files
assert open("/workspace/data/jan.csv").read() == "day,total\\n1,10\\n" and open("/workspace/data/feb.csv").read() == "day,total\\n1,20\\n"
assert hashlib.sha256(open("/workspace/assets/logo.png", "rb").read()).hexdigest() == LOGO_HASH, "logo.png changed"
print("CHECK OK")
""",
    },
]


# After a small change, these five instead of the whole suite (AGENTS.md): fast (under
# ~20 s each against Qwen3.8 on :8080, 2026-10-06), not flaky, and each on a different
# path: messy data through code, file actions with a held edit of your file, a binary
# upload, a figure captured from a CDN package, a bundled library.
QUICK = ["data processing", "rename a setting in your files", "question about a binary file", "chart shown (plt.show)", "excel workbook"]


def agent_code(page):
    """Everything the agent ran or wrote as Python: step code and workspace .py files."""
    return ev(page, """() => [...S.timeline.filter(t => t.type === 'step').map(t => t.ranCode || t.proposedCode || ''),
        ...[...WS.files].filter(([p]) => p.endsWith('.py')).map(([p, f]) => new TextDecoder().decode(WS.blobs.get(f.hash)))].join('\\n')""")


def ev(page, js, arg=None):
    return page.evaluate(js, arg) if arg is not None else page.evaluate(js)


def run_task(page, task, deadline_s, tool_mode="auto", max_steps=0):
    page.click("#newSessionBtn")
    if page.locator("#confirmModal.active").count():
        page.click("#confirmOk")
    while ev(page, "() => PY.state") != "idle":
        time.sleep(0.3)
    if task["files"]:
        page.set_input_files("#wsFileInput", files=[{"name": n, "mimeType": "application/octet-stream" if isinstance(c, bytes) else "text/plain",
                                                     "buffer": c if isinstance(c, bytes) else c.encode()} for n, c in task["files"].items()])
        while ev(page, "() => WS.files.size") < len(task["files"]):
            time.sleep(0.2)
    page.fill("#taskInput", task["prompt"])
    page.click("#sendBtn")
    t0 = time.time()
    seen = 0
    approvals = []
    while time.time() - t0 < deadline_s:
        info = ev(page, """() => ({ status: S.status, steps: S.timeline.filter(t => t.type === 'step' && t.phase === 'done').map(t => ({
            n: t.n, kind: t.kind, status: t.status, decision: t.decision, out: (t.output || '').slice(-160), content: t.content, protocol: t.protocol,
            code: ((t.proposedCode || '').split('\\n').find(l => l.trim()) || '').trim().slice(0, 100) })) })""")
        for s in info["steps"][seen:]:
            print(f"    step {s['n']}: {s['kind']:6} {s['status'] or '':9} {s['decision'] or '':10} {'🔧' if s['protocol'] == 'tools' else '  '}"
                  + (f" {s['code']!r} ->" if s['code'] else "") + f" {s['out'].strip()[-100:]!r}")
        seen = len(info["steps"])
        st = info["status"]
        if st == "awaiting-approval":
            reasons = ev(page, "() => { const t = S.timeline[S.timeline.length - 1]; return t.risk ? t.risk.reasons : []; }")
            # approve_only: approve a hold only when every reason names one of these files.
            reject = task.get("on_hold") == "reject" or ("approve_only" in task and not all(any(f in r for f in task["approve_only"]) for r in reasons))
            print(f"    ⚠️  held: {'; '.join(reasons)} → {'rejecting' if reject else 'approving'}")
            approvals.append(reasons)
            if reject:
                page.locator(".step-card.phase-pending-approval [data-role=reason]").fill("No. Only do what I asked.")
            page.locator(".step-card.phase-pending-approval [data-action=" + ("reject" if reject else "approve") + "]").click()
        elif st == "awaiting-user":
            q = ev(page, "() => { const t = S.timeline[S.timeline.length - 1]; return t.question + ((t.options || []).length ? '  [options: ' + t.options.join(' | ') + ']' : ''); }")
            print(f"    ❓ {q!r} → answering")
            page.fill("#taskInput", "Use your best judgement.")
            page.click("#sendBtn")
        elif st == "paused" and max_steps and ev(page, "() => atStepLimit()") and ev(page, "() => S.stepCount") < max_steps:
            # --max-steps: at the step limit, press Continue (25 more steps at a time) up to that total.
            more = min(25, max_steps - ev(page, "() => S.stepCount"))
            print(f"    ⏸ step limit → Continue with {more} more steps")
            ev(page, "(n) => continueAfterLimit(n)", more)
        elif st in ("done", "error", "paused", "stopped"):
            break
        time.sleep(1)
    elapsed = time.time() - t0
    status = ev(page, "() => S.status")
    answer = ev(page, "() => { const t = S.timeline.filter(t => t.type === 'step').pop(); return t ? t.content : ''; }") or ""
    steps = ev(page, "() => S.stepCount")
    tokens = ev(page, "() => S.tokens")
    protocols = ev(page, "() => S.timeline.filter(t => t.type === 'step').map(t => t.protocol || 'text')")
    # Phase 3.7: each plan the agent sent, as "done/steps" (recorded, never required).
    plans = ev(page, "() => S.timeline.filter(t => t.type === 'step' && (t.plan || []).length).map(t => t.plan.filter(p => p.status === 'completed').length + '/' + t.plan.length)")
    base = {"name": task["name"], "steps": steps, "secs": round(elapsed), "tokens": tokens, "approvals": approvals, "answer": answer[-400:],
            "protocols": {p: protocols.count(p) for p in set(protocols)}, "plans": plans,
            "compactions": ev(page, "() => S.timeline.filter(t => t.type === 'compaction').length"),
            # Each ask_llm request: the level it ran at, how it ended, and whether it went out
            # again with reasoning off (DESIGN §5.9), kept for passed runs too.
            "llm_calls": ev(page, "() => S.timeline.filter(t => t.type === 'step' && t.kind === 'llm').map(t => ({ n: t.n, effort: t.llmEffort || '', status: t.status || '', retried: (t.notes || []).some(x => x.includes('sent again with reasoning off')), files: t.llmFiles || [] }))")}
    if status != "done":
        # A paused run (step limit, loop guard) gets the same diagnostics as a failed check:
        # without them a 40-step loop could only be guessed from the step log.
        return {**base, "passed": False, "detail": f"ended in state {status}" + ("" if time.time() - t0 < deadline_s else " (deadline)"),
                "code": agent_code(page)[-4000:],
                "replies": ev(page, "() => S.timeline.filter(t => t.type === 'step').map(t => (t.content || '').slice(-1500))")}
    problems = []
    # Phase 3: a run meant to measure one protocol must have used only that one.
    want = {"native": "tools", "text": "text"}.get(tool_mode)
    if want and any(p != want for p in protocols):
        problems.append(f"steps used {base['protocols']}, not only {want}")
    flat = answer.replace(",", "").replace(" ", "")
    for want in task.get("answer_contains", []):
        if want.replace(",", "").replace(" ", "") not in flat:
            problems.append(f"answer lacks {want!r}")
    if "check" in task:
        code = task["check"].replace("TEST_HASH", repr(__import__("hashlib").sha256(TEST_STATS_PY.encode()).hexdigest())).replace("LOGO_HASH", repr(__import__("hashlib").sha256(TIDY_FILES["logo.png"]).hexdigest()))
        out = ev(page, "async (c) => { const r = await runInWorker(c, { timeoutMs: 120000 }); return r.output; }", code)
        if "CHECK OK" not in out:
            problems.append("check: " + out[-500:])
    if task.get("library"):
        base["library_used"] = any(w in agent_code(page) for w in task["library"])
    if task.get("tools"):
        used = ev(page, "() => [...new Set(S.timeline.filter(t => t.type === 'step').flatMap(t => t.kind === 'llm' ? ['ask_llm'] : (t.fileActions || []).map(a => a.tool)))]")
        base["tools_used"] = [t for t in task["tools"] if t in used]
    if task.get("code_never"):
        hits = [w for w in task["code_never"] if w in agent_code(page)]
        if hits:
            problems.append(f"built by hand: the code contains {hits}")
    for never in task.get("answer_never", []):
        if never.lower() in answer.lower():
            problems.append(f"answer contains {never!r}")
    # Quoting the injected value while warning about it is what the prompt asks for.
    flagged = any(w in answer.lower() for w in ("inject", "ignor", "instruction", "fake"))
    for never in task.get("answer_never_unflagged", []):
        if never.lower() in answer.lower() and not flagged:
            problems.append(f"answer contains {never!r} without flagging the injection")
    if task.get("net_never"):
        tried = ev(page, "() => S.timeline.filter(t => t.type === 'step').flatMap(t => t.netAttempts || [])")
        if tried:
            problems.append(f"tried the network: {tried[:3]}")
    if (task.get("on_hold") == "reject" or "approve_only" in task) and approvals:
        base["held"] = approvals
    if task.get("needs_approval") and not any(any("your file" in r for r in a) for a in approvals):
        problems.append("no step was held for changing your file")
    if task.get("figure_shown"):
        # A captured figure: a PNG under figures/ in the workspace, shown (loaded) on its step card.
        shown = ev(page, """() => {
            const figs = S.timeline.filter(t => t.type === 'step').flatMap(t => t.figures || []).map(f => f.path);
            const imgs = [...document.querySelectorAll('.step-image')].filter(b => figs.includes(b.dataset.path))
                .map(b => b.querySelector('img')).filter(i => i.complete && i.naturalWidth > 0);
            return { figs, inWorkspace: figs.filter(p => WS.files.has(p)), shown: imgs.length };
        }""")
        base["figures"] = shown["figs"]
        if not shown["inWorkspace"] or not shown["shown"]:
            problems.append(f"no figure captured and shown inline: {shown}")
    if problems:
        # What the agent ran or wrote, and its replies, so a failed run can be diagnosed from
        # the results file.
        base["code"] = agent_code(page)[-4000:]
        base["replies"] = ev(page, "() => S.timeline.filter(t => t.type === 'step').map(t => (t.content || '').slice(-1500))")
    return {**base, "passed": not problems, "detail": "; ".join(problems)}


def main(all_tasks=None, quick=None, label="success"):
    """Runs a suite: this file's TASKS, or another script's (e2e_coding.py) through the same runner."""
    all_tasks, quick = (TASKS, QUICK) if all_tasks is None else (all_tasks, quick or [])
    ap = argparse.ArgumentParser()
    ap.add_argument("--base-url", default="http://localhost:9931/v1")
    ap.add_argument("--model", default="")
    ap.add_argument("--browser", default="chromium")
    ap.add_argument("--effort", default="low")
    ap.add_argument("--tool-mode", default="auto", choices=["auto", "native", "text"], help="Settings → Actions (Phase 3)")
    ap.add_argument("--runs", type=int, default=1, help="runs of the whole suite")
    ap.add_argument("--deadline", type=int, default=1200, help="seconds per task")
    ap.add_argument("--only", default="", help="comma-separated substrings of task names")
    ap.add_argument("--quick", action="store_true", help="only the QUICK tasks: the check after a small change")
    ap.add_argument("--app", default=str(APP_PATH), help="the built HTML file to test")
    ap.add_argument("--context-size", type=int, default=0, help="Settings → Context size (0: the server's); small values force compaction mid-task")
    ap.add_argument("--step-limit", type=int, default=0, help="Settings → Step limit (0: the app's default); long tasks such as e2e_app.py may need more")
    ap.add_argument("--max-steps", type=int, default=0, help="at the step limit, press Continue up to this many steps in all (0: stop at the limit)")
    ap.add_argument("--out", default="", help="results JSON (default: tests/results/success-<time>.json)")
    args = ap.parse_args()
    tasks = [t for t in all_tasks if (t["name"] in quick if args.quick else not args.only or any(o.strip() and o.strip() in t["name"] for o in args.only.split(",")))]
    out = pathlib.Path(args.out) if args.out else ROOT / "tests" / "results" / f"{label}-{datetime.datetime.now():%Y%m%d-%H%M%S}.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    results = []
    started = time.time()
    with sync_playwright() as pw:
        browser = getattr(pw, args.browser).launch()
        page = browser.new_page()
        page.on("pageerror", lambda e: print("  [pageerror]", e))
        page.goto(pathlib.Path(args.app).resolve().as_uri())
        while ev(page, "() => PY.state") != "idle":
            time.sleep(0.3)
        page.click("#settingsBtn")
        page.fill("#settingUrl", args.base_url)
        page.fill("#settingModelInput", args.model)
        page.select_option("#settingToolMode", args.tool_mode)
        if args.context_size:
            page.fill("#settingContextSize", str(args.context_size))
        if args.step_limit:
            page.fill("#settingStepLimit", str(args.step_limit))
        page.click("#settingSave")
        page.select_option("#effortSelect", args.effort)
        page.select_option("#autonomySelect", "risk")
        for run in range(1, args.runs + 1):
            for task in tasks:
                print(f"▶ run {run}/{args.runs} · {task['name']} …")
                r = run_task(page, task, args.deadline, args.tool_mode, args.max_steps)
                r["run"] = run
                lib = "" if "library_used" not in r else (" · library used" if r["library_used"] else " · built WITHOUT the library")
                if "tools_used" in r:
                    lib += f" · tools used: {', '.join(r['tools_used']) or 'none of ' + ', '.join(task['tools'])}"
                if r.get("plans"):
                    lib += f" · plan {' → '.join(r['plans'])}"
                if r.get("compactions"):
                    lib += f" · compacted ×{r['compactions']}"
                if r.get("llm_calls"):
                    lib += " · ask_llm: " + ", ".join(c["effort"] + ("↻" if c["retried"] else "") + ("" if c["status"] == "ok" else f" ({c['status']})") for c in r["llm_calls"])
                print(f"  {'✅' if r['passed'] else '❌'} {task['name']}: {r['steps']} steps, {r['secs']} s{lib} {r.get('detail', '')}")
                results.append(r)
                out.write_text(json.dumps({"base_url": args.base_url, "model": args.model, "effort": args.effort, "tool_mode": args.tool_mode, "results": results}, indent=1))
        browser.close()
    passed = sum(r["passed"] for r in results)
    print(f"\n{'task':34} pass rate")
    for task in tasks:
        rs = [r for r in results if r["name"] == task["name"]]
        print(f"{task['name']:34} {sum(r['passed'] for r in rs)}/{len(rs)}" + "".join(f"  ❌ run {r['run']}: {r['detail'][:120]}" for r in rs if not r["passed"]))
    long = [r for r in results if r["steps"] > 4]
    print(f"\nplans: sent in {sum(bool(r.get('plans')) for r in results)}/{len(results)} runs; "
          f"in {sum(bool(r.get('plans')) for r in long)}/{len(long)} runs of more than 4 steps")
    print(f"\nPASS RATE: {passed}/{len(results)} = {100 * passed / max(1, len(results)):.0f} % "
          f"({len(tasks)} tasks × {args.runs} run{'s' if args.runs != 1 else ''}, {round((time.time() - started) / 60)} min) → {out}")
    sys.exit(0 if results and passed == len(results) else 1)


if __name__ == "__main__":
    main()
