# AiPod · 蓝牙 AI 助手 (Bluetooth Headset AI Assistant)

[![Release](https://img.shields.io/github/v/release/bjmingyang/AiPod?style=flat-square&color=debb72)](https://github.com/bjmingyang/AiPod/releases)
[![Platform](https://img.shields.io/badge/Android-13%2B%20(API%2033%2B)-3DDC84?style=flat-square)](#)
[![Architecture](https://img.shields.io/badge/ABI-arm64--v8a%20(~58MB)-black?style=flat-square)](#)

> **免 Root、零订阅费、纯端侧离线同声传译 + 多场景 AI 录音纪要 + 全品牌蓝牙耳机通用助手。**  
> 完整深度适配 **FIIL GS Links (F048)** 硬件控制与双耳板载录音导出，同时通过「通用蓝牙模式」原生支持 **AirPods / Sony / 小米 / 华为 / 韶音 / 漫步者** 等任意品牌蓝牙耳机。

---

## 核心特性

### 1. 纯离线 + 在线双引擎同声传译（面对面 & YouTube / 系统声音）
- **纯离线流式同传（零网络、零延迟、零费用）**：内置 [Sherpa-ONNX](https://github.com/k2-fsa/sherpa-onnx) 端侧流式双语语音识别 + Google ML Kit 端侧离线翻译 + 系统离线 TTS 播报。
- **App 内置离线模型管理器**：按需一键下载、切换与删除模型（优先官方源，失败自动回退国内镜像）：
  - **全精度旗舰 `fp32`（557 MB）**：最高识别精度与标点断句
  - **轻量极速 `int8`（128 MB）**：更低内存占用与更小体积
- **Gemini Multimodal Live 在线同传**：支持 WebSocket 双向原生音频流低延迟直译。
- **双音源自由组合**：支持 **「麦克风（面对面）」** 与 **「手机声音（YouTube / 播客 / 视频会议实时内录）」**（基于 `AudioPlaybackCapture` 排除自身 UID 实现 100% 无回声全双工）。

### 2. 三大专业录音场景 + 实时离线转文字
- **✦ 会议录音 / ☎ 通话录音 / ◉ 现场录音** 三大黑金全屏场景页，支持边录边用 Sherpa-ONNX 实时出字、随时重命名、录音结束一键生成会议纪要。
- **录音管理**：支持播放、AI 摘要、重命名、Android `FileProvider` 系统分享（微信/飞书/邮件/网盘）、删除二次确认，以及「导入本机任意音频生成会议纪要」。

### 3. 多模型 AI 会议纪要（国内直连免代理）
配置仅保存在本机，不经过任何第三方中转服务器：
- **阿里云通义千问 Qwen**（`dashscope.aliyuncs.com`：`qwen-omni-turbo` 原生音频直传，自动回退本机 Sherpa 转写 + `qwen-plus` 总结）
- **火山引擎豆包 Doubao**（`ark.cn-beijing.volces.com`：本机 Sherpa 离线转写 + 豆包大模型 / `ep-xxxx` 接入点生成会议纪要）
- **Google Gemini**（`gemini-2.5-flash` 原生音频多模态，大文件自动走 Files API）
- **OpenAI 兼容多模态** / **Whisper + LLM 两步引擎**

### 4. 全品牌蓝牙耳机支持 + FIIL 深度控制
- **通用蓝牙模式**：连接市面上任意蓝牙耳机，读取系统标准电量，完整使用同声传译、三场景录音与 AI 纪要。
- **FIIL GS Links (F048) 专属满血控制**：免 Root 经典蓝牙 SPP 秒连、三环电量与双耳录音剩余空间、左右耳板载 Flash 录音列表拉取与 `.ogg` 导出、5 段自定义 EQ 与 12 种预设音效、左右耳触控按键自定义、低延时/蓝牙畅连/提示音设置。

---

## 快速安装

1. 前往 [Releases](https://github.com/bjmingyang/AiPod/releases) 下载 `AiPod-v1.0.0-arm64-v8a-release.apk`（约 58 MB，兼容绝大多数现代安卓手机）。
2. 安装后授予「附近设备（蓝牙）」与「麦克风」权限即可使用。
3. 首次使用纯离线同传时，在「录音 → 同声传译」页点击模型卡片一键下载离线语音模型，即可永久断网使用。

---

## 本地构建

```bash
git clone https://github.com/bjmingyang/AiPod.git
cd AiPod
./gradlew :app:assembleRelease
```

> 构建脚本会自动拉取 `sherpa-onnx-2.0.4.aar` 至 `app/libs/`（已加入 `.gitignore`，不污染仓库体积），产出位于 `app/build/outputs/apk/release/app-arm64-v8a-release.apk`。

---

## 开源致谢 (Acknowledgments)

本项目基于以下优秀开源项目演进而来，特此致谢：
- [FNKG9527/FiilPods](https://github.com/FNKG9527/FiilPods) — FIIL 耳机协议与 HyperOS 蓝牙集成基座
- [OppoPods](https://github.com/chenxy02/OppoPods) — 原始 MIUIX / HyperOS 耳机增强架构
- [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) — 端侧纯离线流式语音识别引擎
