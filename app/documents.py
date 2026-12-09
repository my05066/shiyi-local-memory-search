import io
import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


def chinese_font(size):
    for font, index in [
        ("/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc", 2),
        ("/System/Library/Fonts/PingFang.ttc", 0),
        ("C:/Windows/Fonts/msyh.ttc", 0),
    ]:
        if Path(font).is_file():
            return ImageFont.truetype(font, size, index=index)
    return ImageFont.load_default(size=size)


def pdf_pages(path):
    try:
        import pymupdf
    except ImportError:
        with tempfile.TemporaryDirectory() as temp:
            prefix = str(Path(temp) / "page")
            content = subprocess.check_output(["pdftotext", "-layout", str(path), "-"], timeout=90)
            subprocess.run(["pdftoppm", "-scale-to", "1350", "-png", str(path), prefix],
                           check=True, capture_output=True, timeout=120)
            texts = content.decode(errors="replace").split("\f")
            for index, file in enumerate(sorted(Path(temp).glob("page-*.png"))):
                with Image.open(file) as image:
                    yield texts[index].strip() if index < len(texts) else "", image.copy()
        return
    with pymupdf.open(path) as doc:
        for page in doc:
            text = page.get_text().strip()
            scale = min(2, 1350 / max(page.rect.width, page.rect.height))
            pix = page.get_pixmap(matrix=pymupdf.Matrix(scale, scale), alpha=False)
            yield text, Image.frombytes("RGB", (pix.width, pix.height), pix.samples)


def slide_shapes(shapes):
    for shape in shapes:
        if hasattr(shape, "shapes"):
            yield from slide_shapes(shape.shapes)
        else:
            yield shape


def slide_preview(title, body, pictures):
    canvas = Image.new("RGB", (880, 495), "#f2f7f5")
    draw = ImageDraw.Draw(canvas)
    draw.rectangle((0, 0, 880, 11), fill="#247769")
    draw.text((52, 54), title[:21], fill="#143e38", font=chinese_font(34))
    for i, line in enumerate(re.findall(r"[^\n]{1,28}", body)[:7]):
        draw.text((52, 128 + i * 42), line, fill="#405b59", font=chinese_font(21))
    if pictures:
        picture = pictures[0].copy()
        picture.thumbnail((315, 300))
        canvas.paste(picture, (530, 135))
    return canvas


def office_environment(temp):
    return {**os.environ, "XDG_CACHE_HOME": str(Path(temp) / "cache"),
            "XDG_CONFIG_HOME": str(Path(temp) / "config")}


def presentation_pages(path):
    from pptx import Presentation
    from pptx.enum.shapes import MSO_SHAPE_TYPE

    presentation = Presentation(path)
    with tempfile.TemporaryDirectory() as temp:
        rendered = iter(())
        office = shutil.which("libreoffice") or shutil.which("soffice")
        if office:
            try:
                subprocess.run([
                    office, "-env:UserInstallation=" + (Path(temp) / "profile").as_uri(),
                    "--headless", "--convert-to", "pdf:impress_pdf_Export", "--outdir", temp, str(path),
                ], check=True, capture_output=True, timeout=75, env=office_environment(temp))
                pdf = Path(temp) / (path.stem + ".pdf")
                if pdf.exists():
                    rendered = iter(pdf_pages(pdf))
            except (OSError, subprocess.SubprocessError):
                pass
        try:
            for slide in presentation.slides:
                lines, pictures = [], []
                for shape in slide_shapes(slide.shapes):
                    if shape.has_text_frame:
                        lines.append(shape.text)
                    if shape.has_table:
                        lines.extend(cell.text for row in shape.table.rows for cell in row.cells)
                    if shape.shape_type == MSO_SHAPE_TYPE.PICTURE:
                        try:
                            with Image.open(io.BytesIO(shape.image.blob)) as image:
                                picture = image.convert("RGB")
                                picture.info.update(image.info)
                                pictures.append(picture)
                        except OSError:
                            continue
                text = "\n".join(line for line in lines if line.strip())
                try:
                    _, preview = next(rendered)
                except (StopIteration, OSError, subprocess.SubprocessError):
                    lines = text.splitlines()
                    preview = slide_preview(lines[0] if lines else "幻灯片", "\n".join(lines[1:]), pictures)
                yield text, preview, pictures
        finally:
            if hasattr(rendered, "close"):
                rendered.close()
