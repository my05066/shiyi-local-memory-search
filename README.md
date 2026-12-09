# 拾忆

拾忆在你的电脑上搜索照片、截图、课件和笔记。记得一张截图的颜色、通知上的几个字，或者课件里的一页图，就可以直接用一句话查找。资料夹里的文件留在原处，索引和预览都保存在本机。

适合把同一个项目的材料存散了、截图积了太多，或者只记得内容却忘了文件名和保存位置的时候。

## 能做什么

- 添加一个或多个本地资料夹，后台建立索引并显示进度。系统检测到文件新增、修改或删除后，会更新相应记录。
- 搜索图片中的文字，以及 PDF、PPTX、DOCX、TXT、Markdown 中的内容。扫描 PDF 按页识别，PPTX 的内嵌图片也参与搜索。
- 使用「上个月」「本月」「去年」「今天」「最近」和「截图」「照片」「课件」等描述缩小范围。时间以文件修改时间为准，「最近」指过去 30 天。
- 结果显示缩略图、文件名、相关度及命中片段。PDF 可打开到命中的页，PPTX 可查看命中的幻灯片预览，也可以复制文件的绝对路径。

## 本地运行

建议使用 Python 3.11 或 3.12。在项目目录中运行以下命令：

```bash
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
```

Windows 上用 `.venv\Scripts\activate` 激活环境。离线首次安装时，先在可联网的机器准备与目标系统及 Python 版本匹配的依赖包，再复制到目标电脑，通过 `pip install --no-index --find-links /path/to/wheels -r requirements.txt` 安装。

1. 首次运行时联网下载中文 CLIP 模型。脚本显示下载进度和保存路径，中断后可重复执行。

   ```bash
   python -m tools.download_model
   ```

2. 指定本地模型目录并启动拾忆。

   ```bash
   export SHIYI_CLIP_MODEL="$PWD/models/chinese-clip"
   python -m app.main
   ```

打开 `http://127.0.0.1:8765`，在侧栏填写资料夹的绝对路径。也可以执行 `uvicorn app.main:app --host 127.0.0.1 --port 8765`。使用 `SHIYI_PORT` 可修改默认启动端口，使用 `SHIYI_DATA_DIR` 可另设索引目录。安装模型后请重启拾忆，并点击「重新索引」补齐向量。安装 LibreOffice 可获得按原版式渲染的幻灯片预览，否则使用页内文字和图片生成预览。

### 演示资料

将仓库内 `demo_data` 的绝对路径添加到拾忆即可体验。演示资料包括三张截图、三页 PDF、三张幻灯片、风景图和一份文本笔记。演示 PNG 包含描述元数据，既可供搜索，也可在缺少 OCR 的环境中验证文字排序。PDF 的第二页是只有图像的神经网络结构图。可用 `python -m tools.make_demo` 重新生成示例，中文绘制需要系统安装可用的中文字体，例如 Noto Sans CJK。

运行 `python -m tools.selftest` 会打印语义通道状态，并在临时索引里运行以下查询，逐条打印前三名。需要验证语义模型时，运行 `SHIYI_SELFTEST_REQUIRE_CLIP=1 python -m tools.selftest`。

| 查询 | 预期结果 |
| --- | --- |
| 蓝色背景的Python教程截图 | Python 爬虫教程截图.png |
| 老师发的实验安排表 | 机器学习实验安排.png |
| 神经网络的课件 | 神经网络基础课件.pdf |
| 课表 | 本学期课表.png |
| 风景照片 | 黄昏山谷风景照片.png |
| 训练与复习的本月课件 | 神经网络基础课件.pdf |

### 缺少组件时

中文 CLIP 缺失时，拾忆会显示本地模型提示，并继续使用关键词、颜色和文件元数据。RapidOCR 缺失时，若系统有 Tesseract 和中英文语言包，可继续识别图中文字。两者均不可用时，图片文字搜索依赖文件名和内嵌描述。未安装 watchdog 时使用本地轮询，未安装 PyMuPDF 时可用 Poppler 的 `pdftotext` 和 `pdftoppm` 读取 PDF。演示 PDF 生成也支持本机的 Matplotlib。FastAPI 或 Uvicorn 缺失时，启动命令会改用 Python 标准库的回环 HTTP 服务。

## 三分钟演示

1. **第 1 分钟**　启动拾忆并添加 `demo_data`，观察索引进度和文件数。
2. **第 2 分钟**　搜索「蓝色背景的Python教程截图」和「老师发的实验安排表」，对照结果缩略图和命中片段。
3. **第 3 分钟**　搜索「神经网络的课件」，打开结果里的 PDF 页或查看幻灯片。点击「查看文件位置」，复制原文件路径。

与只支持识别图片中文字的手机相册搜索相比，拾忆也能搜索版式、颜色及文档内容，并把结果定位到课件页。与需要上传附件的通用聊天机器人相比，拾忆持续维护你选定的本地资料库，新增文件会自动进入索引，也不需要为每次搜索重新提交资料。

## 技术架构

后台索引器按文件格式提取正文、图片和页码。RapidOCR 在本机识别图片与扫描页，中文 CLIP 使用图像和文本编码器生成向量。SQLite 保存来源、页码、正文和 float32 向量，NumPy 计算余弦相似度。搜索将语义相似度、中文关键词命中与文件属性加权合并。向量、正文索引和预览缓存都保存在 `data/` 下。整个应用没有外部推理 API，网页也无需加载外部字体或脚本。

| 路径 | 用途 |
| --- | --- |
| `app/main.py` | FastAPI 入口和本地 API |
| `app/indexer.py`、`app/documents.py` | 后台监控和文件解析 |
| `app/models.py` | 中文 CLIP 与 RapidOCR 本地懒加载 |
| `app/store.py`、`app/search.py` | SQLite 持久化和融合排序 |
| `app/static/` | 中文单页界面 |
| `tools/download_model.py` | 下载中文 CLIP 模型 |
| `tools/make_demo.py`、`tools/selftest.py` | 演示资料生成和回归自测 |
| `data/`、`demo_data/` | 本机索引与仓库附带的演示文件 |

技术栈包括 Python、FastAPI、watchdog、transformers、PyTorch、RapidOCR、PyMuPDF、python-pptx、python-docx、Pillow、NumPy、SQLite 及原生 HTML、CSS、JavaScript。
