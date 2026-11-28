"""워커 로그를 웹페이지로 보여준다. Tailscale 주소로만 열어 둔다.

실행: `uv run --env-file .env python -m posture_worker.logview`
- LOG_VIEW_HOST: 바인드 주소. Pi의 Tailscale IP(`tailscale ip -4`)를 넣는다. 기본 127.0.0.1.
- LOG_VIEW_PORT: 기본 8765.
- 쿼리: `?lines=500`(최근 줄 수), `?q=문자열`(포함한 줄만).
"""

import html
import os
from collections import deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

from posture_worker.__main__ import log_dir

DEFAULT_LINES = 300
MAX_LINES = 5000

PAGE = """<!doctype html>
<html lang="ko"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta http-equiv="refresh" content="60">
<title>posture-worker 로그</title>
<style>
:root {{ --bg:#f7f8fa; --fg:#1d2330; --muted:#677084; --line:#e3e6ec; --warn:#a15c00; --err:#b3261e; }}
@media (prefers-color-scheme: dark) {{ :root {{ --bg:#14171d; --fg:#dde2ea; --muted:#8a93a5; --line:#262b35; --warn:#f0b35a; --err:#ff8a80; }} }}
body {{ margin:0; background:var(--bg); color:var(--fg); font:14px/1.5 system-ui, sans-serif; }}
header {{ display:flex; flex-wrap:wrap; gap:12px; align-items:center; padding:12px 16px; border-bottom:1px solid var(--line); }}
h1 {{ font-size:16px; margin:0; }}
form {{ display:flex; gap:8px; flex-wrap:wrap; }}
input {{ font:inherit; padding:4px 8px; }}
.meta {{ color:var(--muted); font-size:12px; }}
pre {{ margin:0; padding:12px 16px; font:12px/1.6 ui-monospace, Menlo, monospace; overflow-x:auto; }}
.WARNING {{ color:var(--warn); }} .ERROR, .CRITICAL {{ color:var(--err); font-weight:600; }}
</style></head><body>
<header><h1>posture-worker 로그</h1>
<form><input id="q" name="q" placeholder="참여자 ID·문자열" value="{q}">
<input id="lines" name="lines" type="number" min="1" max="{max_lines}" value="{lines}">
<button>보기</button></form>
<span class="meta">{path} · {shown}줄 · 60초마다 새로고침</span></header>
<pre>{body}</pre>
<script>window.scrollTo(0, document.body.scrollHeight)</script>
</body></html>
"""


def tail(path, lines: int, q: str) -> list[str]:
    if not path.exists():
        return []
    with path.open(encoding="utf-8", errors="replace") as f:
        return list(deque((ln.rstrip("\n") for ln in f if q in ln), maxlen=lines))


def render_line(line: str) -> str:
    parts = line.split(" ", 3)
    level = parts[2] if len(parts) > 2 else ""
    return f'<span class="{html.escape(level)}">{html.escape(line)}</span>'


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlparse(self.path)
        if url.path != "/":
            self.send_error(404)
            return
        qs = parse_qs(url.query)
        q = qs.get("q", [""])[0]
        try:
            lines = min(max(int(qs.get("lines", [DEFAULT_LINES])[0]), 1), MAX_LINES)
        except ValueError:
            lines = DEFAULT_LINES
        path = log_dir() / "worker.log"
        shown = tail(path, lines, q)
        body = "\n".join(render_line(ln) for ln in shown) or "(로그 없음)"
        page = PAGE.format(q=html.escape(q, quote=True), lines=lines, max_lines=MAX_LINES,
                           path=html.escape(str(path)), shown=len(shown), body=body)
        data = page.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):  # 접속 로그는 남기지 않는다
        pass


def main() -> None:
    host = os.environ.get("LOG_VIEW_HOST", "127.0.0.1")
    port = int(os.environ.get("LOG_VIEW_PORT", "8765"))
    ThreadingHTTPServer((host, port), Handler).serve_forever()


if __name__ == "__main__":
    main()
