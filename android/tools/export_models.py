"""导出拾忆的本地模型并校验特征向量。"""

import argparse
import gc
from importlib.util import find_spec
import os
from pathlib import Path
import shutil
import tempfile

import numpy as np
import onnx
import onnxruntime as ort
from PIL import Image
import torch
from transformers import BertTokenizer, ChineseCLIPModel, ChineseCLIPProcessor
import yaml

ANDROID = Path(__file__).resolve().parents[1]
ROOT = ANDROID.parent
ASSETS = ANDROID / "app/src/main/assets"
TEXTS = ("蓝色背景的Python教程截图", "老师发的实验安排表")


class Vision(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.encoder = model.vision_model
        self.projection = model.visual_projection

    def forward(self, pixel_values):
        return self.projection(self.encoder(pixel_values=pixel_values).pooler_output)


class Text(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.encoder = model.text_model
        self.projection = model.text_projection

    def forward(self, input_ids, attention_mask, token_type_ids):
        outputs = self.encoder(input_ids=input_ids, attention_mask=attention_mask,
                               token_type_ids=token_type_ids)
        # 文本分支按原方法使用首标记的隐状态。
        return self.projection(outputs.last_hidden_state[:, 0, :])


def session(path):
    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    options.enable_cpu_mem_arena = False
    return ort.InferenceSession(str(path), sess_options=options,
                                providers=["CPUExecutionProvider"])


def verify(path, inputs, expected, threshold):
    actual, = session(path).run(None, inputs)
    if actual.shape != expected.shape or actual.shape[1] != 512:
        raise ValueError(f"{path.name} 输出形状不符合预期：{actual.shape}")
    actual = actual.astype(np.float64)
    expected = expected.astype(np.float64)
    cosine = (actual * expected).sum(axis=1) / (
        np.linalg.norm(actual, axis=1) * np.linalg.norm(expected, axis=1))
    print(f"{path.name} 余弦：" + "，".join(f"{value:.8f}" for value in cosine), flush=True)
    if not np.all(cosine >= threshold):
        raise ValueError(f"{path.name} 的余弦低于 {threshold}")


def export(model_dir, out):
    processor = ChineseCLIPProcessor.from_pretrained(model_dir, local_files_only=True)
    model = ChineseCLIPModel.from_pretrained(model_dir, local_files_only=True,
                                            attn_implementation="eager").eval()
    with Image.open(ROOT / "demo_data/Python 爬虫教程截图.png") as image:
        pixels = processor(images=image.convert("RGB"), return_tensors="pt")
    words = processor(text=list(TEXTS), padding=True, truncation=True, max_length=64,
                      return_tensors="pt")
    branches = (
        ("clip_vision", Vision(model), pixels, model.get_image_features),
        ("clip_text", Text(model), words, model.get_text_features),
    )
    references = {}
    for name, branch, inputs, reference in branches:
        names = (["pixel_values"] if name == "clip_vision" else
                 ["input_ids", "attention_mask", "token_type_ids"])
        axes = {key: {0: "batch"} for key in (*names, "embedding")}
        if name == "clip_text":
            for key in names:
                axes[key][1] = "sequence"
        with torch.no_grad():
            expected = reference(**inputs)
            torch.testing.assert_close(branch(**inputs), expected)
            torch.onnx.export(branch, tuple(inputs[key] for key in names), out / f"{name}.onnx",
                              input_names=names, output_names=["embedding"], dynamic_axes=axes,
                              opset_version=14, dynamo=False)
        references[name] = ({key: value.numpy() for key, value in inputs.items()},
                            expected.numpy())
    return references


def copy_ocr(destination):
    package = Path(find_spec("rapidocr_onnxruntime").origin).parent
    config = yaml.safe_load((package / "config.yaml").read_text(encoding="utf-8"))
    for section in ("Det", "Rec", "Cls"):
        model = package / config[section]["model_path"]
        shutil.copyfile(model, destination / model.name)
    recognition = config["Rec"]
    dictionary = recognition.get("rec_keys_path")
    metadata = session(package / recognition["model_path"]).get_modelmeta().custom_metadata_map
    if "character" in metadata:
        (destination / "字典.txt").write_text(metadata["character"].rstrip("\n") + "\n",
                                               encoding="utf-8")
    elif dictionary:
        shutil.copyfile(package / dictionary, destination / "字典.txt")
    else:
        raise ValueError("识别模型缺少字符字典")


def write_fixtures(model_dir):
    tokenizer = BertTokenizer(vocab_file=str(model_dir / "vocab.txt"))
    cases = [*TEXTS, "课表", "风景照片", "  Café，ＡＢＣ\t实验🧪 [MASK]", "", "课表" * 40]
    lines = []
    for case in cases:
        result = tokenizer(case, truncation=True, max_length=64)
        ids = " ".join(map(str, result["input_ids"]))
        lines.append(case.replace("\t", "\\t") + "\t" + ids)
    path = ANDROID / "app/src/test/resources/bert.tsv"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def record_sizes(label, paths):
    paths = list(paths)
    print(label)
    for path in paths:
        print(f"  {path.name}  {path.stat().st_size / 1e6:.3f} MB")
    print(f"  合计  {sum(path.stat().st_size for path in paths) / 1e6:.3f} MB")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model-dir", type=Path,
                        default=Path(os.environ.get("SHIYI_CLIP_MODEL_DIR",
                                                   ROOT.parent / "models/chinese-clip")))
    parser.add_argument("--out", type=Path, default=ROOT / ".cache/android-models")
    parser.add_argument("--reuse-fp32", action="store_true", help="复用输出目录中的原始模型和校验向量")
    args = parser.parse_args()
    args.out = args.out.resolve()
    args.out.mkdir(parents=True, exist_ok=True)
    # 量化内部也会写临时文件，统一放在磁盘上的输出目录。
    os.environ["TMPDIR"] = str(args.out)
    tempfile.tempdir = str(args.out)
    from onnxruntime.quantization import QuantType, quantize_dynamic

    torch.set_num_threads(2)
    with tempfile.TemporaryDirectory(dir=args.out) as temporary:
        staging = Path(temporary)
        models = staging / "models"
        ocr = staging / "ocr"
        models.mkdir()
        ocr.mkdir()
        references = {}
        if args.reuse_fp32:
            for name in ("clip_vision", "clip_text"):
                with np.load(args.out / f"{name}.npz") as fixture:
                    references[name] = ({key: fixture[key] for key in fixture.files if key != "expected"},
                                        fixture["expected"])
        else:
            references = export(args.model_dir, args.out)
            for name, (inputs, expected) in references.items():
                np.savez(args.out / f"{name}.npz", expected=expected, **inputs)
        gc.collect()
        fp32 = []
        for name, (inputs, expected) in references.items():
            source = args.out / f"{name}.onnx"
            target = models / source.name
            is_vision = name == "clip_vision"
            verify(source, inputs, expected, .99)
            # 对所有支持动态量化的常量权重使用逐通道有符号八位整数。
            # 图像首层卷积保留全精度，因为目标运行时的 CPU 执行端不支持 ConvInteger。
            quantize_dynamic(
                source, target, weight_type=QuantType.QInt8, per_channel=True,
                nodes_to_exclude=["/encoder/embeddings/patch_embedding/Conv"] if is_vision else None,
            )
            if is_vision:
                graph = onnx.load(target, load_external_data=False).graph
                if any(node.op_type == "ConvInteger" for node in graph.node):
                    raise ValueError("图像模型含有运行时不支持的 ConvInteger 节点")
                print("图像模型算子校验通过，ConvInteger 节点数为 0", flush=True)
                del graph
            # 图像分支保留首层全精度后，参考样例的余弦约为 0.979。
            # 文字分支也量化词表，向量容差单独设置，检索表现由示例排名校验。
            verify(target, inputs, expected, .97 if is_vision else .95)
            fp32.append(source)
        shutil.copyfile(args.model_dir / "vocab.txt", models / "vocab.txt")
        if not args.reuse_fp32:
            copy_ocr(ocr)
            write_fixtures(args.model_dir)
        record_sizes("原始语义模型", fp32)
        record_sizes("随包语义模型与词表", sorted(models.iterdir()))
        ocr_files = (ASSETS / "ocr") if args.reuse_fp32 else ocr
        record_sizes("随包文字识别模型与字典", sorted(ocr_files.iterdir()))
        for directory in (models, ocr):
            destination = ASSETS / directory.name
            destination.mkdir(parents=True, exist_ok=True)
            for path in directory.iterdir():
                shutil.move(path, destination / path.name)


if __name__ == "__main__":
    main()
