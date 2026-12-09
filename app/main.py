import mimetypes
import os
import re
from contextlib import asynccontextmanager
from pathlib import Path

from .indexer import Indexer
from .search import search
from .store import IMAGE_EXT, Store

STATIC = Path(__file__).parent / "static"


class Service:
    def __init__(self):
        self.store = Store()
        self.indexer = Indexer(self.store)

    def dispatch(self, method, path, query, body):
        if path == "/api/health" and method == "GET":
            return {"ok": True}
        if path == "/api/folders":
            if method == "GET":
                return {"folders": self.store.folders()}
            if method == "POST":
                folder = body.get("path")
                if not isinstance(folder, str) or not folder.strip():
                    raise ValueError("请输入资料夹的完整路径。")
                try:
                    return {"path": self.indexer.add_folder(folder.strip())}
                except OSError:
                    raise ValueError("找不到该资料夹，或当前没有读取权限。") from None
        if path == "/api/index" and method == "POST":
            self.indexer.queue(force=body.get("force") is True)
            return {"queued": True}
        if path == "/api/status" and method == "GET":
            return self.indexer.status()
        if path == "/api/search" and method == "GET":
            limit = query.get("limit", "24")
            if not re.fullmatch(r"[0-9]{1,3}", limit) or not 1 <= int(limit) <= 100:
                raise ValueError("结果数量须为 1 到 100。")
            q = query.get("q", "")
            if len(q) > 300:
                raise ValueError("搜索内容最多 300 字。")
            return {"results": search(self.store, q, int(limit))}
        match = re.fullmatch(r"/api/files/(\d+)/(image|pdf|location)", path)
        if match and method == "GET":
            with self.store.connect() as db:
                row = db.execute("SELECT path FROM files WHERE id=?", (int(match[1]),)).fetchone()
            if row:
                file = Path(row["path"])
                if match[2] == "location":
                    if file.is_file():
                        return {"path": str(file), "directory": str(file.parent)}
                elif self.safe_file(file):
                    if match[2] == "image" and file.suffix.lower() in IMAGE_EXT:
                        return file
                    if match[2] == "pdf" and file.suffix.lower() == ".pdf":
                        return file
        raise FileNotFoundError("找不到对应的资料。")

    def safe_file(self, file):
        return file.is_file() and any(file.resolve().is_relative_to(folder) for folder in self.store.folders())


def asset(path, service):
    if path == "/":
        return STATIC / "index.html"
    if path in {"/static/style.css", "/static/app.js"}:
        return STATIC / path.rsplit("/", 1)[-1]
    if re.fullmatch(r"/thumbs/[a-f0-9]{32}\.webp", path):
        file = service.store.thumbs / path.rsplit("/", 1)[-1]
        if file.is_file() and not file.is_symlink():
            return file
    raise FileNotFoundError("找不到对应的资料。")


def handle(service, method, path, query, body):
    try:
        if not isinstance(body, dict):
            raise ValueError("提交内容格式不正确。")
        result = (service.dispatch(method, path, query, body) if path.startswith("/api/")
                  else asset(path, service) if method == "GET" else None)
        if result is None:
            raise FileNotFoundError("找不到对应的资料。")
        return 200, result
    except ValueError as error:
        return 400, {"detail": str(error)}
    except FileNotFoundError as error:
        return 404, {"detail": str(error)}


def origin_allowed(origin, host, method):
    local = re.fullmatch(r"(?:127\.0\.0\.1|localhost)(?::\d{1,5})?", host or "")
    return bool(local and (method == "GET" or not origin or origin == f"http://{host}"))


try:
    from fastapi import FastAPI, Request
    from fastapi.concurrency import run_in_threadpool
    from fastapi.responses import FileResponse, JSONResponse
except ImportError:
    app = None
else:
    @asynccontextmanager
    async def lifespan(application):
        application.state.service = Service()
        application.state.service.indexer.start()
        try:
            yield
        finally:
            application.state.service.indexer.close()

    app = FastAPI(title="拾忆", lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)

    @app.api_route("/{route:path}", methods=["GET", "POST"])
    async def request_handler(route: str, request: Request):
        if not origin_allowed(request.headers.get("origin"), request.headers.get("host"), request.method):
            return JSONResponse({"detail": "请从本地拾忆页面提交。"}, status_code=403)
        try:
            body = await request.json() if request.method == "POST" else {}
        except ValueError:
            return JSONResponse({"detail": "提交内容格式不正确。"}, status_code=400)
        status, result = await run_in_threadpool(
            handle, request.app.state.service, request.method, "/" + route, dict(request.query_params), body,
        )
        if isinstance(result, Path):
            return FileResponse(result, media_type=mimetypes.guess_type(result)[0] or "application/octet-stream",
                                headers={"Cache-Control": "no-cache"})
        return JSONResponse(result, status_code=status)


def main():
    port = int(os.getenv("SHIYI_PORT", "8765"))
    if app is not None:
        try:
            import uvicorn
        except ImportError:
            pass
        else:
            uvicorn.run(app, host="127.0.0.1", port=port)
            return
    from .local_http import serve

    serve(Service(), port)


if __name__ == "__main__":
    main()
