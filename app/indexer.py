import hashlib
import logging
import os
import re
import threading
from contextlib import suppress
from pathlib import Path

from PIL import Image, ImageOps

from .documents import pdf_pages, presentation_pages
from .models import image_colors, models
from .store import IMAGE_EXT, SUPPORTED


def chunks(text):
    current = ""
    for paragraph in re.split(r"\n+", text):
        paragraph = paragraph.strip()
        for offset in range(0, len(paragraph), 480):
            part = paragraph[offset:offset + 480]
            if current and len(current) + len(part) > 480:
                yield current
                current = ""
            current = f"{current}\n{part}".strip()
    if current:
        yield current


def metadata_text(image):
    exif = image.getexif()
    return "\n".join(str(value) for value in [
        image.info.get("Description"), exif.get(270),
    ] if isinstance(value, str))


class Indexer:
    def __init__(self, store):
        self.store = store
        self.condition = threading.Condition()
        self.status_data = dict(running=False, total=0, completed=0, current="", errors=[])
        self.pending = False
        self.force = False
        self.stopped = False
        self.thread = None
        self.observer = None
        self.watched = set()
        self.polling = False

    def start(self):
        try:
            from watchdog.events import FileSystemEventHandler
            from watchdog.observers import Observer

            indexer = self

            class Handler(FileSystemEventHandler):
                def on_any_event(self, event):
                    if event.event_type in {"created", "deleted", "moved", "modified", "closed"}:
                        paths = (event.src_path, getattr(event, "dest_path", ""))
                        if (event.is_directory and event.event_type != "modified") or any(Path(path).suffix.lower() in SUPPORTED for path in paths):
                            indexer.queue()

            self.handler = Handler()
            self.observer = Observer()
            self.observer.start()
        except (ImportError, OSError):
            self.observer = None
            self.polling = True
        self.thread = threading.Thread(target=self.work, name="资料索引", daemon=True)
        self.thread.start()
        self.queue()

    def close(self):
        if self.observer:
            self.observer.stop()
            self.observer.join()
        with self.condition:
            self.stopped = True
            self.condition.notify_all()
        if self.thread:
            self.thread.join(timeout=3)

    def add_folder(self, path):
        folder = Path(path).expanduser().resolve(strict=True)
        if not folder.is_dir():
            raise ValueError("请输入一个资料夹的路径。")
        if folder.is_relative_to(self.store.directory):
            raise ValueError("请选择索引数据目录之外的资料夹。")
        with self.store.connect() as db:
            db.execute("INSERT OR IGNORE INTO folders VALUES(?)", (str(folder),))
        self.queue()
        return str(folder)

    def queue(self, force=False):
        with self.condition:
            self.pending = True
            self.force = self.force or force
            self.condition.notify()

    def status(self):
        with self.condition:
            snapshot = dict(self.status_data)
            snapshot["running"] = snapshot["running"] or self.pending
        with self.store.connect() as db:
            snapshot["files"] = db.execute("SELECT COUNT(*) FROM files").fetchone()[0]
            snapshot["records"] = db.execute("SELECT COUNT(*) FROM records").fetchone()[0]
        snapshot["model"] = {"loaded": models.clip is not None, "error": models.clip_error}
        snapshot["warnings"] = [models.ocr_error] if models.ocr_error else []
        return snapshot

    def work(self):
        while True:
            with self.condition:
                self.condition.wait_for(lambda: self.pending or self.stopped, timeout=2 if self.polling else None)
                if self.stopped:
                    return
                force = self.force
                self.pending = self.force = False
                self.status_data = dict(running=True, total=0, completed=0, current="", errors=[])
            try:
                self.scan(force)
            except Exception:
                logging.exception("扫描资料夹失败")
                with self.condition:
                    self.status_data["errors"] = ["扫描资料夹失败，请检查读取权限后重试。"]
            finally:
                with self.condition:
                    self.status_data.update(running=False, current="")

    def scan(self, force=False):
        roots = [Path(folder) for folder in self.store.folders()]
        for root in roots:
            if self.observer and root not in self.watched and root.is_dir():
                try:
                    self.observer.schedule(self.handler, str(root), recursive=True)
                    self.watched.add(root)
                except OSError:
                    self.polling = True
        previous = {row["path"]: row for row in self.store.files()}
        found = {}
        errors = []
        skipped = []
        for root in roots:
            if not root.is_dir():
                errors.append(f"暂时无法读取资料夹：{root}")
                skipped.append(root)
                continue

            def on_error(error):
                skipped.append(Path(error.filename))
                errors.append(f"无法读取：{error.filename}")

            for directory, children, files in os.walk(root, onerror=on_error):
                children[:] = [name for name in children if not name.startswith(".")
                               and Path(directory, name) != self.store.directory]
                for name in files:
                    path = Path(directory, name)
                    if path.suffix.lower() in SUPPORTED and not name.startswith((".", "~$")) and not path.is_symlink():
                        with suppress(OSError):
                            if path.is_file():
                                found[str(path)] = path.stat()
        profile = "2:" + models.name
        changed = []
        for name, stat in found.items():
            stamp = f"{stat.st_mtime_ns}:{stat.st_size}:{stat.st_ctime_ns}"
            old = previous.get(name)
            if force or not old or old["stamp"] != stamp or old["profile"] != profile:
                changed.append((Path(name), stat, stamp))
        with self.condition:
            self.status_data["total"] = len(changed)
        for missing in previous.keys() - found.keys():
            if not any(Path(missing).is_relative_to(root) for root in skipped):
                self.store.remove(missing)
        for count, (path, stat, stamp) in enumerate(changed, 1):
            if self.stopped:
                break
            with self.condition:
                self.status_data["current"] = path.name
            try:
                self.store.replace(path, stat, stamp, profile, self.extract(path, stamp))
            except Exception:
                logging.exception("无法索引 %s", path)
                errors.append(f"无法索引：{path.name}")
            with self.condition:
                self.status_data["completed"] = count
        with self.condition:
            self.status_data["errors"] = errors[:20]

    def extract(self, path, stamp):
        suffix = path.suffix.lower()
        records = []

        def add(kind, text="", page=None, image=None, preview=None, recognize=False):
            thumb = None
            if preview is not None:
                key = f"{path}:{stamp}:{len(records)}".encode()
                thumb = hashlib.blake2b(key, digest_size=16).hexdigest() + ".webp"
                thumbnail = preview.copy()
                thumbnail.thumbnail((720, 480))
                target = self.store.thumbs / thumb
                temporary = target.with_suffix(".tmp")
                thumbnail.convert("RGB").save(temporary, "WEBP", quality=85)
                temporary.replace(target)
            visual = ""
            if image is not None:
                if recognize:
                    text = "\n".join(filter(None, (text, metadata_text(image), models.recognize(image))))
                vector = models.encode(image=image)
                visual = image_colors(image)
            else:
                vector = models.encode(text=text or path.stem)
            records.append((kind, page, text.strip(), thumb,
                            vector.tobytes() if vector is not None else None,
                            models.name if vector is not None else None, visual))

        if suffix in IMAGE_EXT:
            with Image.open(path) as original:
                add("图片", image=ImageOps.exif_transpose(original), recognize=True)
        elif suffix == ".pdf":
            for number, (text, preview) in enumerate(pdf_pages(path), 1):
                scanned = len(re.sub(r"\s+", "", text)) < 24
                add("PDF", text, number, image=preview if scanned else None, preview=preview, recognize=scanned)
        elif suffix == ".pptx":
            for number, (text, preview, pictures) in enumerate(presentation_pages(path), 1):
                add("幻灯片", text, number, preview=preview)
                for picture in pictures:
                    add("幻灯片图片", text, number, image=picture, preview=preview, recognize=True)
        else:
            if suffix == ".docx":
                from docx import Document

                document = Document(path)
                sections = []
                for paragraph in document.paragraphs:
                    sections.append(paragraph.text)
                for table in document.tables:
                    sections.extend(" ".join(cell.text for cell in row.cells) for row in table.rows)
                text = "\n".join(sections)
            else:
                data = path.read_bytes()
                try:
                    text = data.decode("utf-8-sig")
                except UnicodeDecodeError:
                    text = data.decode("gb18030", errors="replace")
            for part in list(chunks(text)) or [""]:
                add("文档", part)
        return records
