import os
import sqlite3
from contextlib import contextmanager
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
IMAGE_EXT = {".png", ".jpg", ".jpeg", ".webp", ".bmp"}
SUPPORTED = IMAGE_EXT | {".pdf", ".pptx", ".docx", ".txt", ".md"}


class Store:
    def __init__(self, directory=None):
        self.directory = Path(directory or os.getenv("SHIYI_DATA_DIR", ROOT / "data")).resolve()
        self.thumbs = self.directory / "thumbs"
        self.thumbs.mkdir(parents=True, exist_ok=True)
        with self.connect() as db:
            db.executescript("""
                PRAGMA journal_mode=WAL;
                CREATE TABLE IF NOT EXISTS folders(path TEXT PRIMARY KEY);
                CREATE TABLE IF NOT EXISTS files(
                    id INTEGER PRIMARY KEY, path TEXT UNIQUE, mtime REAL NOT NULL,
                    stamp TEXT NOT NULL, profile TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS records(
                    id INTEGER PRIMARY KEY, file_id INTEGER REFERENCES files(id) ON DELETE CASCADE,
                    kind TEXT, page INTEGER, body TEXT, thumb TEXT, vector BLOB,
                    model TEXT, visual TEXT
                );
                CREATE INDEX IF NOT EXISTS records_file ON records(file_id);
            """)

    @contextmanager
    def connect(self):
        db = sqlite3.connect(self.directory / "index.sqlite3", timeout=15)
        db.row_factory = sqlite3.Row
        db.execute("PRAGMA foreign_keys=ON")
        try:
            with db:
                yield db
        finally:
            db.close()

    def folders(self):
        with self.connect() as db:
            return [row[0] for row in db.execute("SELECT path FROM folders ORDER BY path")]

    def files(self):
        with self.connect() as db:
            return list(db.execute("SELECT * FROM files"))

    def replace(self, path, stat, stamp, profile, records):
        with self.connect() as db:
            file_id = db.execute("""
                INSERT INTO files(path,mtime,stamp,profile) VALUES(?,?,?,?)
                ON CONFLICT(path) DO UPDATE SET mtime=excluded.mtime, stamp=excluded.stamp,
                    profile=excluded.profile RETURNING id
            """, (str(path), stat.st_mtime, stamp, profile)).fetchone()[0]
            old = list(db.execute("SELECT thumb FROM records WHERE file_id=?", (file_id,)))
            db.execute("DELETE FROM records WHERE file_id=?", (file_id,))
            db.executemany("""
                INSERT INTO records(file_id,kind,page,body,thumb,vector,model,visual)
                VALUES(?,?,?,?,?,?,?,?)
            """, [(file_id, *record) for record in records])
        self.clean_thumbs(old)

    def remove(self, path):
        with self.connect() as db:
            old = list(db.execute("""
                SELECT thumb FROM records JOIN files ON files.id=records.file_id WHERE files.path=?
            """, (str(path),)))
            db.execute("DELETE FROM files WHERE path=?", (str(path),))
        self.clean_thumbs(old)

    def clean_thumbs(self, rows):
        with self.connect() as db:
            for name, in rows:
                if name and not db.execute("SELECT 1 FROM records WHERE thumb=?", (name,)).fetchone():
                    try:
                        (self.thumbs / name).unlink(missing_ok=True)
                    except OSError:
                        pass

    def records(self):
        with self.connect() as db:
            return list(db.execute("""
                SELECT records.*, files.path, files.mtime, files.id AS source_id
                FROM records JOIN files ON files.id=records.file_id
            """))
