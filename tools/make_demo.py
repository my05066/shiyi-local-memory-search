import argparse
import sys
import tempfile
from pathlib import Path

from PIL import Image, ImageDraw, PngImagePlugin
from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.util import Inches, Pt

if __package__ in {None, ""}:
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.documents import chinese_font
from app.store import ROOT

DEFAULT = ROOT / "demo_data"


def save_png(image, path, description):
    info = PngImagePlugin.PngInfo()
    info.add_text("Description", description)
    image.save(path, pnginfo=info)


def diagram():
    image = Image.new("RGB", (1100, 720), "#f3f8f6")
    draw = ImageDraw.Draw(image)
    draw.text((75, 61), "神经网络结构图", font=chinese_font(55), fill="#184438")
    draw.text((76, 149), "输入层  ·  隐藏层  ·  输出层", font=chinese_font(27), fill="#407367")
    columns = [[(245, y) for y in (325, 450, 575)],
               [(550, y) for y in (267, 378, 490, 601)],
               [(855, y) for y in (379, 501)]]
    for left, right in zip(columns, columns[1:]):
        for x, y in left:
            for tx, ty in right:
                draw.line((x, y, tx, ty), fill="#aec8bc", width=3)
    for column, fill in zip(columns, ("#80b9a4", "#258572", "#174d44")):
        for x, y in column:
            draw.ellipse((x - 24, y - 24, x + 24, y + 24), fill=fill, outline="white", width=4)
    return image


def make_images(folder):
    blue = Image.new("RGB", (1100, 700), "#11275e")
    draw = ImageDraw.Draw(blue)
    draw.rounded_rectangle((65, 53, 1035, 646), radius=32, fill="#162f6a", outline="#3860a9", width=3)
    for x, color in zip((110, 137, 164), ("#ee959e", "#ffcf8a", "#80d8c1")):
        draw.ellipse((x, 91, x + 13, 104), fill=color)
    draw.text((108, 143), "Python 爬虫教程", font=chinese_font(54), fill="#eff6ff")
    draw.text((110, 228), "第一课 · 发出请求并读取网页", font=chinese_font(25), fill="#a8c9ff")
    code = ["import requests", "", 'url = "https://example.org"', "response = requests.get(url)",
            "print(response.status_code)", "print(response.text[:200])"]
    for i, line in enumerate(code):
        draw.text((112, 302 + 46 * i), line, font=chinese_font(28), fill="#aeeaff")
    save_png(blue, folder / "Python 爬虫教程截图.png", "Python 爬虫教程。第一课：发出请求并读取网页。")

    notice = Image.new("RGB", (1050, 700), "#fafbf9")
    draw = ImageDraw.Draw(notice)
    draw.rounded_rectangle((62, 55, 988, 644), radius=28, fill="white", outline="#cadad0", width=3)
    draw.rectangle((64, 62, 985, 79), fill="#367b66")
    draw.text((115, 122), "课程通知", font=chinese_font(29), fill="#367b66")
    draw.text((115, 200), "机器学习实验安排", font=chinese_font(58), fill="#19332c")
    lines = ["时间  ·  周三 14:00—16:00", "地点  ·  信息楼 B206 实验室", "内容  ·  模型训练与结果记录"]
    for i, line in enumerate(lines):
        draw.text((119, 333 + 75 * i), line, font=chinese_font(32), fill="#334d46")
    save_png(notice, folder / "机器学习实验安排.png", "机器学习实验安排表。周三 14:00—16:00，信息楼 B206 实验室。")

    schedule = Image.new("RGB", (1050, 700), "#fcf6ed")
    draw = ImageDraw.Draw(schedule)
    draw.text((78, 62), "本学期课表", font=chinese_font(54), fill="#624030")
    columns = ["时间", "周一", "周二", "周三", "周四", "周五"]
    rows = [columns, ["上午", "高等数学", "数据结构", "英语", "机器学习", "自习"],
            ["下午", "体育", "操作系统", "实验课", "线性代数", "数据库"],
            ["晚上", "自习", "选修", "自习", "选修", "复习"]]
    for i, row in enumerate(rows):
        for j, label in enumerate(row):
            x, y = 78 + 148 * j, 181 + 100 * i
            draw.rounded_rectangle((x, y, x + 141, y + 91), radius=9,
                                   fill="#e9c7ac" if i == 0 else "#fffdfa")
            draw.text((x + 12, y + 30), label, font=chinese_font(23), fill="#624030")
    save_png(schedule, folder / "本学期课表.png", "本学期课表。周一高等数学，周三下午实验课，周五下午数据库。")

    landscape = Image.new("RGB", (1100, 700))
    draw = ImageDraw.Draw(landscape)
    for y in range(700):
        fraction = y / 700
        color = tuple(round(a + (b - a) * fraction) for a, b in zip((65, 123, 152), (252, 200, 145)))
        draw.line((0, y, 1100, y), fill=color)
    draw.ellipse((814, 120, 910, 216), fill="#ffdc9d")
    draw.polygon([(0, 491), (217, 238), (347, 382), (497, 188), (757, 471), (930, 309), (1100, 462),
                  (1100, 700), (0, 700)], fill="#375563")
    draw.polygon([(0, 522), (263, 433), (503, 514), (756, 426), (1100, 488), (1100, 700), (0, 700)], fill="#274e47")
    draw.polygon([(0, 565), (300, 573), (544, 525), (794, 566), (1100, 541), (1100, 700), (0, 700)], fill="#427675")
    save_png(landscape, folder / "黄昏山谷风景照片.png", "黄昏的山谷风景。远山、湖水和落日。")


def make_pdf(folder, artwork):
    title = "神经网络基础"
    contents = [
        "神经网络由相互连接的计算节点构成。输入层接收特征，隐藏层提取表示，输出层给出预测结果。",
        "训练与复习：使用损失函数衡量预测误差，再通过反向传播和梯度下降更新参数。",
    ]
    target = folder / "神经网络基础课件.pdf"
    try:
        import pymupdf
    except ImportError:
        from matplotlib import rc_context
        from matplotlib.backends.backend_pdf import PdfPages
        from matplotlib.figure import Figure
        from matplotlib.font_manager import FontProperties

        font = FontProperties(fname=chinese_font(20).path)
        with rc_context({"pdf.fonttype": 42}), PdfPages(target) as pdf:
            for i in range(3):
                figure = Figure(figsize=(8, 5.2))
                if i == 1:
                    with Image.open(artwork) as image:
                        axes = figure.add_axes([.04, .04, .92, .92])
                        axes.imshow(image)
                        axes.axis("off")
                else:
                    figure.text(.08, .8, title if i == 0 else "训练与复习", fontproperties=font,
                                fontsize=30, color="#204f44")
                    content = contents[i // 2]
                    for row, start in enumerate(range(0, len(content), 26)):
                        figure.text(.08, .65 - .08 * row, content[start:start + 26],
                                    fontproperties=font, fontsize=15)
                pdf.savefig(figure)
        return
    with pymupdf.open() as doc:
        for i in range(3):
            page = doc.new_page(width=800, height=520)
            if i == 1:
                page.insert_image(pymupdf.Rect(36, 24, 764, 500), filename=str(artwork))
            else:
                page.insert_text((55, 90), title if i == 0 else "训练与复习", fontsize=34, fontname="china-s")
                page.insert_textbox(pymupdf.Rect(55, 146, 730, 420), contents[i // 2],
                                    fontsize=19, fontname="china-s")
        doc.save(target)


def make_ppt(folder, artwork):
    presentation = Presentation()
    presentation.slide_width = Inches(12)
    presentation.slide_height = Inches(7)
    slides = [
        ("机器学习入门", "从数据到预测\n特征、模型与验证"),
        ("神经网络结构示例", "观察隐藏层之间的连接"),
        ("实验复盘", "比较训练集和验证集上的误差\n记录参数、结果与下一步"),
    ]
    for i, (title, body) in enumerate(slides):
        slide = presentation.slides.add_slide(presentation.slide_layouts[6])
        background = slide.background.fill
        background.solid()
        background.fore_color.rgb = RGBColor.from_string("EFF6F2")
        for value, top, size in [(title, .65, 35), (body, 1.8 if i != 1 else 6, 22)]:
            frame = slide.shapes.add_textbox(Inches(.65), Inches(top), Inches(10), Inches(.9)).text_frame
            for j, line in enumerate(value.splitlines()):
                paragraph = frame.paragraphs[0] if j == 0 else frame.add_paragraph()
                paragraph.text = line
                paragraph.font.size = Pt(size)
                paragraph.font.name = "Noto Sans CJK SC"
                paragraph.font.color.rgb = RGBColor.from_string("204F44")
        if i == 1:
            slide.shapes.add_picture(str(artwork), Inches(3.2), Inches(1.45), height=Inches(4.4))
    presentation.save(folder / "机器学习入门课件.pptx")


def make_demo(folder=DEFAULT):
    folder = Path(folder).resolve()
    folder.mkdir(parents=True, exist_ok=True)
    make_images(folder)
    with tempfile.TemporaryDirectory() as temp:
        artwork = Path(temp) / "network.png"
        save_png(diagram(), artwork, "神经网络结构图：输入层、隐藏层、输出层。")
        make_pdf(folder, artwork)
        make_ppt(folder, artwork)
    (folder / "周三实验笔记.txt").write_text(
        "周三实验笔记\n\n记录训练集和验证集上的模型误差。\n下次尝试调整学习率，并保存不同参数的结果。\n",
        encoding="utf-8",
    )
    return folder


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="生成拾忆示例资料")
    parser.add_argument("directory", nargs="?", default=DEFAULT)
    print(f"示例资料已保存到 {make_demo(parser.parse_args().directory)}")
