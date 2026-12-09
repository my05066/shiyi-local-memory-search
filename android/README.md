# 拾忆安卓版

## 工程结构

| 路径 | 职责 |
| --- | --- |
| `app/` | 手机端应用，负责界面、相册读取、后台索引、文字识别和搜索 |
| `app/src/main/assets/` | 随包语义模型、文字识别模型、词表和示例相册 |
| `harness/` | 独立的桌面验证程序，用示例相册检查模型推理和搜索排名 |
| `tools/export_models.py` | 导出、量化和校验模型，并更新随包资产 |

## 重新导出模型

在仓库根目录运行。先准备本地原始语义模型目录，其中应包含模型权重、配置、图片预处理配置和 `vocab.txt`。根目录的依赖文件包含模型加载和文字识别所需的依赖，导出还需要下列附加包。

```bash
python -m pip install -r requirements.txt onnx PyYAML
python android/tools/export_models.py --model-dir /path/to/local-model
```

原始导出文件与量化临时文件默认写入仓库的 `.cache/android-models/`，可用 `--out` 指定其他磁盘目录。已有原始导出文件和对应的 `.npz` 校验数据时，可在同一命令上加 `--reuse-fp32`，只重做语义模型量化与校验。校验通过的模型写入 `app/src/main/assets/models/`。

## 本机构建

准备 Android SDK 36 和 JDK 17 或更高版本。在 `android/` 目录执行以下命令构建调试包。

```bash
./gradlew :app:assembleDebug
```

构建签名发布包时，在本机用户级的 `~/.gradle/gradle.properties` 中配置四项签名属性。以下值均为占位符。密钥文件放在仓库外，由构建者在本机保管。

```properties
storeFile=/path/to/release.keystore
storePassword=<密钥库密码>
keyAlias=<密钥别名>
keyPassword=<密钥密码>
```

```bash
./gradlew :app:assembleRelease
```

安装包位于 `app/build/outputs/apk/` 下。

## v1.1 更新

- 修复了点开图片时查看器闪退的问题。启动时分别保护窗口布局、系统栏外观和边距设置，布局加载失败时启用备用界面。
- 图片解码按长边目标 1600 → 1080 → 720 像素逐档重试，优先使用 `RGB_565`。
- 未捕获的异常会记录在应用私有目录 `crash-logs/` 中，可在「使用指南」页底部的「运行记录」查看和分享最近一条记录。
- 查看器支持双指缩放、保存副本、分享、用系统相册打开，以及查看文件名、日期和大小。
