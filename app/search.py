import re
from datetime import datetime, timedelta
from pathlib import Path

import numpy as np

from .models import models
from .store import IMAGE_EXT

TIME_WORDS = ("上个月", "本月", "去年", "今天", "最近")
TYPE_WORDS = {
    "截图": IMAGE_EXT, "照片": IMAGE_EXT, "图片": IMAGE_EXT,
    "文档": {".docx", ".pdf", ".md", ".txt"},
    "课件": {".pdf", ".pptx"}, "幻灯片": {".pptx"},
    "pdf": {".pdf"}, "ppt": {".pptx"}, "pptx": {".pptx"},
}
COLORS = ("蓝色", "绿色", "红色", "黄色", "白色", "黑色")
FILLER = r"老师发的|发给我的|那张|那个|那份|帮我找|找一下|有关|关于|背景|上面有|[的和与里]"


def time_range(word, now):
    today = now.replace(hour=0, minute=0, second=0, microsecond=0)
    month = today.replace(day=1)
    year = month.replace(month=1)
    if word == "今天":
        return today, today + timedelta(days=1)
    if word == "本月":
        return month, (month + timedelta(days=32)).replace(day=1)
    if word == "上个月":
        return (month - timedelta(days=1)).replace(day=1), month
    if word == "去年":
        return year.replace(year=year.year - 1), year
    return now - timedelta(days=30), now + timedelta(seconds=1)


def parse(query):
    lower = query.casefold()
    time = next((word for word in TIME_WORDS if word in lower), None)
    types = [word for word in TYPE_WORDS if word in lower]
    colors = [word for word in COLORS if word in lower]
    clean = lower
    for word in sorted([*TIME_WORDS, *types, *colors], key=len, reverse=True):
        clean = clean.replace(word, " ")
    fragments = re.findall(r"[a-z0-9]+|[一-鿿]+", re.sub(FILLER, " ", clean))
    terms = {}
    for part in fragments:
        if re.fullmatch(r"[一-鿿]+", part) and len(part) > 2:
            terms[part] = 2.0
            for index in range(len(part) - 1):
                terms[part[index:index + 2]] = 1.0
        else:
            terms[part] = 1.5
    return time, types, colors, terms


def excerpt(body, terms):
    flat = re.sub(r"\s+", " ", body).strip()
    positions = [flat.casefold().find(term) for term in terms]
    hit = min((p for p in positions if p >= 0), default=0)
    start = max(0, hit - 26)
    return ("…" if start else "") + flat[start:start + 116] + ("…" if len(flat) > start + 116 else "")


def search(store, query, limit=24):
    query = query.strip()
    if not query:
        return []
    time, types, colors, terms = parse(query)
    window = time_range(time, datetime.now()) if time else None
    rows = store.records()
    vector = models.encode(text=query, wait=False) if any(row["model"] == models.name for row in rows) else None
    candidates = {}
    for row in rows:
        path = Path(row["path"])
        suffix = path.suffix.lower()
        if window and not window[0].timestamp() <= row["mtime"] < window[1].timestamp():
            continue
        if types and not any(suffix in TYPE_WORDS[word] for word in types):
            continue
        name = path.stem.casefold()
        body = re.sub(r"\s+", " ", row["body"]).casefold()
        keyword = sum(
            weight * (.60 + .40 * (term in body) if term in name else .55 * (term in body))
            for term, weight in terms.items()
        ) / max(1, sum(terms.values()))
        semantic = 0.0
        if vector is not None and row["vector"] and row["model"] == models.name:
            other = np.frombuffer(row["vector"], dtype="<f4")
            if other.shape == vector.shape:
                cosine = float(np.dot(vector, other))
                semantic = min(1., max(0., (cosine - .15) / .65))
        visual = sum(color in row["visual"] for color in colors) / max(1, len(colors))
        if terms and keyword == semantic == visual == 0:
            continue
        if colors and not terms and semantic == visual == 0:
            continue
        if not any((terms, types, colors, time, semantic)):
            continue
        date_or_type = bool(types or window)
        image_hint = .04 if any(word in name for word in types) else 0.
        score = .52 * keyword + .35 * semantic + .13 * visual + .10 * date_or_type + image_hint
        if vector is None:
            score /= .75
        key = (row["source_id"], row["page"])
        if key in candidates and candidates[key]["score"] >= score:
            continue
        thumb = f"/thumbs/{row['thumb']}" if row["thumb"] else (
            f"/api/files/{row['source_id']}/image" if suffix in IMAGE_EXT else None
        )
        candidates[key] = dict(
            id=row["source_id"], name=path.name, path=str(path), kind=row["kind"], page=row["page"],
            thumbnail=thumb, score=score, snippet=excerpt(row["body"], terms),
            modified=datetime.fromtimestamp(row["mtime"]).date().isoformat(),
        )
    results = sorted(candidates.values(), key=lambda item: (-item["score"], item["name"], item["page"] or 0))
    for item in results:
        item["score"] = round(min(1., item["score"]), 3)
    return results[:limit]
