#!/usr/bin/env python3
"""Where the Word engine breaks its pages, against where Word itself does.

    python tools/word-pages/compare.py [path to chrome]

Needs playwright for Python, and a Chromium: its own, or the one given. Run it after an engine or a
font is updated. It is a measurement and not a check: read the numbers against the ones below.

Calibri.docx and Cambria.docx are made-up words in nine pages. The .pages.json beside each is the
text of every page as Word broke them, taken from its own PDF. Each file is laid out twice: with its
font missing, as on a phone before the fonts were bundled, and with the bundled one in its place.

2026-12-22, silurus-ooxml 0.91.2:  Calibri 9 of 9 pages, 90%   Cambria 9 of 9 pages, 91%
The real fonts on a PC gave the same, so what is left is the engine and not the fonts.
"""
import http.server
import json
import re
import sys
import threading
import zipfile
from io import BytesIO
from pathlib import Path

from playwright.sync_api import sync_playwright

HERE = Path(__file__).resolve().parent
APP = HERE.parents[1] / "app/src/main"
READERS = APP / "assets/readers"
ORIGIN = (APP / "java/dev/niccc2007/filet/readers/page/ReaderOrigin.kt").read_text(encoding="utf8")
# The page's own policy, as the app sends it: a font it would refuse on the phone is refused here.
POLICY = "".join(re.findall(r'"([^"]*)"', ORIGIN.split("const val POLICY")[1].split("fun headers")[0]))
TYPES = {"html": "text/html", "js": "text/javascript", "mjs": "text/javascript", "css": "text/css", "wasm": "application/wasm", "ttf": "font/ttf"}
MISSING = "Nofont"
state = {"document": b"", "swap": None, "said": []}


class Page(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        path, _, query = self.path.partition("?")
        body, kind = None, "text/plain"
        if path == "/document":
            body = state["document"]
        elif path == "/say":
            from urllib.parse import unquote
            state["said"].append(json.loads(unquote(query[2:])))
            body = b""
        elif path.startswith("/engine/") and ".." not in path and (READERS / path[8:]).is_file():
            body, kind = (READERS / path[8:]).read_bytes(), TYPES.get(path.rsplit(".", 1)[-1], "application/octet-stream")
            if path.endswith("filet-fonts.js") and state["swap"]:
                body = body.replace(f"for: '{state['swap']}'".encode(), f"for: '{MISSING}'".encode())
        self.send_response(200 if body is not None else 403)
        for k, v in {"Content-Security-Policy": POLICY, "Content-Type": kind, "Content-Length": str(len(body or b"")), "Cache-Control": "no-store"}.items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body or b"")

    def log_message(self, *_):
        pass


def without(font):
    """The file with its font under a name nothing has, so that not even this computer's own is used."""
    out = BytesIO()
    with zipfile.ZipFile(HERE / f"{font}.docx") as z, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as o:
        for i in z.infolist():
            b = z.read(i)
            o.writestr(i, b.replace(font.encode(), MISSING.encode()) if i.filename.endswith(".xml") else b)
    return out.getvalue()


def words(font):
    """Six words at a time, and the page each is on in Word. One cut by a page's end is left out."""
    pages = json.loads((HERE / f"{font}.pages.json").read_text(encoding="utf8"))
    out = []
    for n, page in enumerate(pages):
        w = page.split()
        out += [(" ".join(w[i:i + 6]), n) for i in range(0, len(w) - 5, 6)]
    return len(pages), out


def laid_out(browser, base, font, swap):
    state.update(document=without(font), swap=font if swap else None, said=[])
    tab = browser.new_page(viewport={"width": 384, "height": 780})
    tab.goto(f"{base}/engine/filet-word.html")
    tab.evaluate("o => filetStart('k', 'X-Filet-Key', o)", {"ground": "#222222", "worker": True})
    said = lambda name: [s for s in state["said"] if s["is"] == name]
    for _ in range(120):
        tab.wait_for_timeout(250)
        if any(s.get("all") for s in said("count")) or said("failed"):
            break
    total, want = words(font)
    tab.evaluate("l => filet.headings(l)", [w for w, _ in want][:1990])
    for _ in range(80):
        tab.wait_for_timeout(250)
        if sum(len(s["entries"]) for s in said("contents")) >= min(len(want), 1990):
            break
    tab.close()
    got = [int(e["mark"]) if e["mark"] else -1 for s in said("contents") for e in s["entries"]]
    both = [(a, b) for (_, a), b in zip(want, got) if b >= 0]
    pages = max([s["pages"] for s in said("count")], default=0)
    return f"{pages} of {total} pages, {100 * sum(a == b for a, b in both) // max(1, len(both))}% of {len(both)} pieces on Word's page"


def main():
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Page)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    base = f"http://127.0.0.1:{server.server_port}"
    with sync_playwright() as p:
        own = {"executable_path": sys.argv[1], "headless": False, "args": ["--headless=new"]} if len(sys.argv) > 1 else {}
        browser = p.chromium.launch(**own)
        for font in ("Calibri", "Cambria"):
            print(f"{font}, missing:  {laid_out(browser, base, font, swap=False)}")
            print(f"{font}, bundled:  {laid_out(browser, base, font, swap=True)}")
        browser.close()


if __name__ == "__main__":
    main()
