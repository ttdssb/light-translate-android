# 轻译 Android 版 · LightTranslate Android

一款 **100% 脱离谷歌服务** 的纯本地离线神经网络翻译安卓应用，支持 **「混元 HY-MT1.5-1.8B 离线大模型」** 与 **「Opus-MT ONNX 极速小模型」** 双引擎一键切换。

## 核心功能

- **双引擎一键切换（首页顶部 + 划词弹窗）**
  - **混元 HY-MT1.5-1.8B（GGUF · 推荐）**：腾讯混元专为端侧离线翻译训练的 1.8B 大模型，**1 个模型直译 33+ 种语言**（含中文/繁中/粤语/英/日/韩/法/德/西/俄/葡/意/阿/越/泰/印尼等），长文本上下文连贯自然，内置 `llama.cpp` ARM64 `dotprod`/`i8mm` 硬件加速与实时逐字流式输出。
  - **极速离线（Opus-MT ONNX）**：基于 ONNX Runtime + 自研纯 Kotlin SentencePiece Unigram 分词器 + KV-Cache 快速解码，轻量省电、短句秒翻，支持任意两种语言经英语中转互译。
- **自主按需下载 + 断点续传**
  - 默认走 **`hf-mirror.com`** 国内镜像源（免梯直连，也可在设置中切回 HuggingFace 官方源），支持 HTTP `Range` 断点续传与手动暂停；模型下载后全程 100% 断网运行。
- **全系统划词弹窗翻译（`ACTION_PROCESS_TEXT`）**
  - 在微信、浏览器、PDF 阅读器或笔记中长按选中外文，点击系统弹出菜单里的 **「轻译」** 即可弹出悬浮卡片离线翻译，无需悬浮窗/无障碍权限、不抢剪贴板，弹窗内同样支持一键切换引擎。
- **纯离线拍照 / 相册原图贴字翻译**
  - 内置 `PaddleOCR v4`（ONNX）中英多语文字检测与识别引擎，无需联网与谷歌服务；支持直接调用相机拍照或导入相册图片，将译文按背景自适应配色直接回贴到图片原位，支持双指缩放、译图/原图/文字对照切换、一键保存相册与复制全部译文。
- **深浅色自适应 + 语音朗读 + 历史记录**
  - 跟随手机系统深浅色模式（支持手动切换），内置系统离线 TTS 朗读与本地翻译历史记录。

## 本地编译方式

需要 JDK 17、Android SDK (API 35) 与 Gradle 8.11+：

```powershell
gradle testDebugUnitTest
gradle assembleRelease
```

生成的安装包位于 `app/build/outputs/apk/release/app-release.apk`。

## License

[MIT License](LICENSE)
