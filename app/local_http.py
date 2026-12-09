import json
import mimetypes
import shutil
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qsl, unquote, urlsplit


def serve(service, port):
    from .main import handle, origin_allowed

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            self.respond()

        def do_POST(self):
            self.respond()

        def respond(self):
            url = urlsplit(self.path)
            if not origin_allowed(self.headers.get("Origin"), self.headers.get("Host"), self.command):
                status, result = 403, {"detail": "请从本地拾忆页面提交。"}
            else:
                try:
                    size = int(self.headers.get("Content-Length", "0"))
                    if not 0 <= size <= 65536:
                        raise ValueError
                    body = json.loads(self.rfile.read(size)) if size else {}
                except ValueError:
                    status, result = 400, {"detail": "提交内容格式不正确。"}
                else:
                    status, result = handle(
                        service, self.command, unquote(url.path), dict(parse_qsl(url.query)), body,
                    )
            if isinstance(result, Path):
                try:
                    stream = result.open("rb")
                except OSError:
                    status, result = 404, {"detail": "找不到对应的资料。"}
                else:
                    with stream:
                        self.send_response(status)
                        self.send_header("Content-Type", mimetypes.guess_type(result)[0] or "application/octet-stream")
                        self.send_header("Content-Length", str(result.stat().st_size))
                        self.send_header("Cache-Control", "no-cache")
                        self.end_headers()
                        shutil.copyfileobj(stream, self.wfile)
                    return
            payload = json.dumps(result, ensure_ascii=False).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)

    with ThreadingHTTPServer(("127.0.0.1", port), Handler) as server:
        service.indexer.start()
        print(f"拾忆已启动。请打开 http://127.0.0.1:{port}", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
        finally:
            service.indexer.close()
