import logging
import os
import shutil
import subprocess
import threading

import numpy as np

logger = logging.getLogger(__name__)


class LocalModels:
    def __init__(self):
        self.name = os.getenv("SHIYI_CLIP_MODEL", "OFA-Sys/chinese-clip-vit-base-patch16")
        self.lock = threading.Lock()
        self.ocr_lock = threading.Lock()
        self.clip = None
        self.ocr = None
        self.clip_error = ""
        self.ocr_error = ""

    def encode(self, *, text=None, image=None, wait=True):
        if not self.lock.acquire(blocking=wait):
            return None
        try:
            if self.clip_error:
                return None
            if self.clip is None:
                try:
                    import torch
                    from transformers import ChineseCLIPModel, ChineseCLIPProcessor

                    processor = ChineseCLIPProcessor.from_pretrained(self.name, local_files_only=True)
                    model = ChineseCLIPModel.from_pretrained(self.name, local_files_only=True).eval()
                    self.clip = torch, processor, model
                except Exception as error:
                    self.clip_error = "加载失败，请检查本地模型路径和依赖。"
                    logger.error("中文 CLIP 加载失败（%s）：%s", self.name, error)
                    return None
            torch, processor, model = self.clip
            try:
                with torch.inference_mode():
                    if image is not None:
                        inputs = processor(images=image.convert("RGB"), return_tensors="pt")
                        features = model.get_image_features(**inputs)
                    else:
                        inputs = processor(text=[text], return_tensors="pt", truncation=True, max_length=64)
                        features = model.get_text_features(**inputs)
                if not isinstance(features, torch.Tensor):
                    features = features.pooler_output
                if features is None:
                    raise ValueError("模型返回空特征")
                vector = features[0].float().cpu().numpy()
                norm = np.linalg.norm(vector)
                return (vector / norm).astype("<f4") if norm else None
            except Exception as error:
                logger.error("中文 CLIP %s推理失败，已跳过本次向量编码：%s",
                             "图片" if image is not None else "文本", error)
                return None
        finally:
            self.lock.release()

    def recognize(self, image):
        with self.ocr_lock:
            if self.ocr is None and not self.ocr_error:
                try:
                    from rapidocr_onnxruntime import RapidOCR

                    self.ocr = RapidOCR()
                except Exception:
                    self.ocr_error = "图片文字识别组件不可用。请安装 RapidOCR 并重新索引。"
            if self.ocr:
                result, _ = self.ocr(np.asarray(image.convert("RGB"))[:, :, ::-1].copy())
                return "\n".join(line[1] for line in result or [])
        if shutil.which("tesseract"):
            from io import BytesIO

            stream = BytesIO()
            image.save(stream, format="PNG")
            result = subprocess.run(
                ["tesseract", "stdin", "stdout", "-l", "chi_sim+eng"],
                input=stream.getvalue(), capture_output=True, timeout=45,
            )
            return result.stdout.decode(errors="replace").strip()
        return ""


models = LocalModels()


def image_colors(image):
    rgb = np.asarray(image.convert("RGB").resize((48, 48)), dtype=np.float32)
    r, g, b = rgb.reshape(-1, 3).T
    masks = {
        "蓝色": (b > r + 24) & (b > g + 12),
        "绿色": (g > r + 17) & (g > b + 10),
        "红色": (r > g + 25) & (r > b + 22),
        "黄色": (r > b + 40) & (g > b + 30) & (g > r * .72),
        "白色": (rgb.min(axis=2).ravel() > 220),
        "黑色": (rgb.max(axis=2).ravel() < 55),
    }
    return " ".join(name for name, mask in masks.items() if mask.mean() >= .22)
