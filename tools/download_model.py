from pathlib import Path

from huggingface_hub import snapshot_download


def main():
    target = Path(__file__).resolve().parents[1] / "models" / "chinese-clip"
    print(f"正在下载中文 CLIP 模型到 {target}", flush=True)
    path = snapshot_download(
        repo_id="OFA-Sys/chinese-clip-vit-base-patch16",
        local_dir=target,
    )
    print(f"模型已准备就绪：{path}")


if __name__ == "__main__":
    main()
