import os
import sys
import tempfile
import time
from pathlib import Path

from PIL import Image

if __package__ in {None, ""}:
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.documents import pdf_pages
from app.indexer import Indexer
from app.models import models
from app.search import search
from app.store import ROOT, Store
from tools.make_demo import make_demo

QUERIES = [
    ("蓝色背景的Python教程截图", "Python 爬虫教程截图.png"),
    ("老师发的实验安排表", "机器学习实验安排.png"),
    ("神经网络的课件", "神经网络基础课件.pdf"),
    ("课表", "本学期课表.png"),
    ("风景照片", "黄昏山谷风景照片.png"),
    ("训练与复习的本月课件", "神经网络基础课件.pdf"),
]


def wait_until(predicate, seconds=45):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if predicate():
            return True
        time.sleep(.15)
    return False


def main():
    print("正在检查语义通道（中文 CLIP）…", flush=True)
    text_vector = models.encode(text="蓝色背景的教程截图")
    image_vector = models.encode(image=Image.new("RGB", (32, 32), "blue")) if models.clip else None
    if text_vector is not None and image_vector is not None:
        print("语义通道已启用，中文 CLIP 图文编码正常。", flush=True)
    else:
        reason = models.clip_error or "中文 CLIP 已加载，但图文编码未全部成功。"
        if os.getenv("SHIYI_SELFTEST_REQUIRE_CLIP") == "1":
            print(f"失败  语义通道不可用：{reason}", flush=True)
            return 1
        print(f"【降级提示】语义通道验证未通过：{reason} 自测继续运行。", flush=True)

    (ROOT / "data").mkdir(exist_ok=True)
    checks = []

    def check(label, passed):
        checks.append(bool(passed))
        print(f"{'通过' if passed else '失败'}  {label}")

    with tempfile.TemporaryDirectory(prefix="selftest-", dir=ROOT / "data") as temp:
        temp = Path(temp)
        watched = make_demo(temp / "资料")
        store = Store(temp / "index")
        indexer = Indexer(store)
        indexer.add_folder(watched)
        indexer.scan()
        check("资料夹索引完成", indexer.status()["files"] == 7 and not indexer.status()["errors"])
        seen = store.records()
        for query, expected in QUERIES:
            result = search(store, query, 3)
            ranked = " ｜ ".join(
                f"{item['name']}" + (f"（{item['page']}）" if item["page"] else "")
                + f" {item['score']:.3f}" for item in result
            )
            print(f"查询「{query}」前三名：{ranked or '无'}")
            check(expected, expected in [item["name"] for item in result])

        pdf = watched / "神经网络基础课件.pdf"
        pages = list(pdf_pages(pdf))
        check("PDF 共三页，第二页只有图片", len(pages) == 3 and not pages[1][0].strip())
        pdf_rows = [row for row in seen if row["kind"] == "PDF"]
        check("PDF 页码及缩略图", [row["page"] for row in pdf_rows] == [1, 2, 3]
              and all((store.thumbs / row["thumb"]).is_file() for row in pdf_rows))
        check("幻灯片及内嵌图片记录", sum(row["kind"] == "幻灯片" for row in seen) == 3
              and any(row["kind"] == "幻灯片图片" and row["page"] == 2 for row in seen))
        check("去年过滤近期文件", not search(store, "去年的课表"))

        indexer.start()
        path = watched / "观测清单.txt"
        def observation(query):
            return any(item["name"] == path.name for item in search(store, query))

        try:
            path.write_text("测试新增观测条目", encoding="utf-8")
            check("自动索引新增文件", wait_until(lambda: observation("新增观测条目")))
            path.write_text("校准记录完成", encoding="utf-8")
            check("自动更新修改后的正文", wait_until(lambda: observation("校准记录完成")))
            path.unlink()
            check("自动移除已删除文件", wait_until(lambda: not any(row["path"] == str(path) for row in store.files())))
        finally:
            indexer.close()
        if indexer.polling:
            print("文件监控使用本地轮询。")
        if models.ocr_error:
            print(models.ocr_error)
    print(f"汇总：通过 {sum(checks)} 项，失败 {len(checks) - sum(checks)} 项。")
    return 0 if all(checks) else 1


if __name__ == "__main__":
    raise SystemExit(main())
