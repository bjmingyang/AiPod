# AiPod · 蓝牙 AI 助手 (Bluetooth Headset AI Assistant)

[![Release](https://img.shields.io/github/v/release/bjmingyang/AiPod?style=flat-square&color=debb72)](https://github.com/bjmingyang/AiPod/releases)
[![Platform](https://img.shields.io/badge/Android-13%2B%20(API%2033%2B)-3DDC84?style=flat-square)](#)
[![Architecture](https://img.shields.io/badge/ABI-arm64--v8a%20(~58MB)-black?style=flat-square)](#)

> **免 Root、零订阅费、纯端侧离线同声传译 + 多场景 AI 录音纪要 + 分耳机专属配置页。**  
> 深度复活停服的 **FIIL GS Links (F048)** 硬件控制与双耳板载录音导出，同时通过「通用蓝牙配置页」原生支持 **山水 Sansui / AirPods / Sony / 小米 / 华为 / 漫步者** 等任意品牌蓝牙耳机。

---

## 核心特性（v1.2.0）

### 1. 「离线模型中心」+ 纯离线 / 在线双引擎双向同声传译
- **中 ↔ 英 双向自动互译**：无需反复手动切换翻译方向，毫秒级判定中/英文语种并自动路由对应离线翻译与 TTS 语音播报。
- **独立「离线模型中心」管理页**：统一查看已用存储、按需一键下载/热切换/删除 4 套离线语音识别引擎（GitHub 官方源 + 国内镜像自动容错）与 ML Kit 离线翻译语言包（中 / 英 / 日 / 韩）：
  - **SenseVoice-Small 高精度（约 230 MB + Silero VAD）**：**国内机型首推**，内置 ONNX 运行、免 Google 服务，支持中/英/日/韩/粤多语种整句识别与自动标点，准确率大幅优于流式小模型。
  - **Sherpa 流式旗舰 `fp32`（557 MB）**：480ms 边说边出字、中英双语零延迟。
  - **Sherpa 流式轻量 `int8`（128 MB）**：更低内存占用与体积。
  - **Google 官方离线语音（`com.google.android.tts`）**：面向海外/完整 GMS 机型，内置 Play 商店指引与 4.5 秒无响应超时自动回退保护。
- **Gemini Multimodal Live 在线同传**：支持 WebSocket 双向原生音频流低延迟直译。
- **双音源全双工**：支持 **「麦克风（面对面）」** 与 **「手机声音（YouTube / 播客 / 线上会议实时内录）」**（`AudioPlaybackCapture` + `excludeUid` 零回声）。

### 2. 分耳机专属配置页（`HeadsetProfile`）
模仿原版 FIIL+ / FiilPods 按机型能力裁剪页面，**不支持的选项彻底隐藏，展示的每一项都真实生效**：
- **FIIL GS Links (`FIIL_F048`) / 其他 FIIL Mate 机型**：完整 4-Tab（`主页 / 录音 / 音效 / 设置`），免 Root 经典蓝牙 SPP 秒连、官方产品图、三环电量与双耳录音剩余空间、板载 Flash 录音拉取与 `.ogg` 导出、5 段自定义 EQ / 12 种预设、左右耳触控按键、低延时/蓝牙畅连/提示音。
- **通用蓝牙耳机（山水 / Sony / AirPods / 小米等）**：自动切换为**精简 3-Tab（`主页 / 录音 / 设置`）**，隐藏不生效的 FIIL 私有硬件项；主页提供**真实系统电量单环**、实时 A2DP/HFP 连接态、100% 生效的系统媒体音量条与播控键、系统蓝牙详情与系统音效/杜比均衡器面板直达。
- **未连接设备**：简洁的 AiPod 引导页与免耳机本机即用 AI 工具入口。

### 3. 三大专业录音场景 + 多模型 AI 会议纪要（国内直连免代理）
- **✦ 会议录音 / ☎ 通话录音 / ◉ 现场录音**：三大黑金全屏场景页，默认开启实时离线转文字，支持重命名、系统分享（`FileProvider`）、二次确认删除与外部音频导入生成纪要。
- **多模型自由切换（API Key 仅存本机）**：
  - **阿里云通义千问 Qwen**（`dashscope.aliyuncs.com`：`qwen-omni-turbo` 原生音频直传 / 自动回退本机转写 + `qwen-plus` 总结）
  - **火山引擎豆包 Doubao**（`ark.cn-beijing.volces.com`：本机离线转写 + 豆包大模型 / `ep-xxxx` 接入点）
  - **Google Gemini**（`gemini-2.5-flash` 原生音频多模态，大文件自动走 Files API）
  - **OpenAI 兼容多模态** / **Whisper + LLM 两步引擎**

---

## 技术限制、设计取舍与工程绕过方案

在真实安卓设备（如未 Root 的 **Redmi K70 · 小米 HyperOS · Android 16**）与多副耳机实机联调过程中，我们遇到了大量来自 **系统权限、厂商 ROM、蓝牙私有协议与硬件固件** 的硬限制。下面如实记录每一条限制的成因、为什么这样设计，以及 AiPod 采用的合法工程解决/绕过方案：

### 总览速查表

| 遇到的限制 | 根因 | AiPod 的工程方案 / 绕过思路 |
|---|---|---|
| 未 Root 手机无法 Hook 系统蓝牙 | Android 安全沙箱禁止非 Root 进程注入系统服务 | 改用 App 内直连 **FIIL 原厂 SPP RFCOMM** + **BLE GATT** 双通道回退 |
| 国产系统默认语音识别无法真正离线 | 小米 HyperOS 默认绑定的小爱引擎为纯云端 ASR | 内置原生 C++/ONNX **`sherpa-onnx`**，直接吃 PCM 流彻底绕过系统 ASR |
| Google 离线识别在国行手机无响应 | `com.google.android.tts` 在国行非 GMS 机型被服务端 flag 禁用 | 引入 **SenseVoice-Small (230MB) + Silero VAD** 平替；Google 通道加 4.5s 超时自动回退 |
| 戴耳机录 YouTube / 会议声音弹「共享屏幕」 | Android 10+ 仅允许 `MediaProjection` 做应用内录，且禁用通话流 | 严格使用合法 `USAGE_MEDIA/GAME/UNKNOWN` + `excludeUid` 防回声 + 复用会话减少弹窗 |
| 第三方耳机设置无效、电量不准/串台 | 各品牌耳机私有协议封闭，标准接口无分体电量 | 引入 `HeadsetProfile` 分耳机页面路由，切设备清旧态 + 三路标准蓝牙真电量同步 |
| FIIL 原厂云端停服、畅连与录音互斥、LDAC 锁死 | 服务器下线 + 固件互斥逻辑 + 芯片侧加密激活校验 | 自带多模型 Key 替代云端；识别拒绝码 `status=7` 给出指引；LDAC 诚实提示不破解 |
| 豆包/纯文本千问不直接接收 `.ogg` 音频 | 不同大模型 API 对音频格式与大小限制迥异 | 小 WAV 走多模态直传，大文件/`.ogg`/纯文本模型自动走「本地离线转写 → 云端纪要」 |
| 模型动辄数百 MB 导致安装包过大 | 全架构 `.so` + 多模型打包会超 700 MB | `arm64-v8a` ABI 瘦身包（~58 MB）+ App 内「离线模型中心」按需拉取与镜像兜底 |

---

### 1. 免 Root 直连耳机：绕过 Xposed/LSPosed 依赖
- **限制**：原版 FiilPods 依赖 Root + LSPosed Hook `com.android.bluetooth` 与 `com.xiaomi.bluetooth`，绝大多数日常主力机没有 Root 权限，根本无法运行。
- **为什么这么做 & 怎么绕过**：
  - 实测逆向确认 FIIL Mate 系列耳机在已经连上手机经典蓝牙音频时，开放了一条自定义 **SPP RFCOMM** 服务通道（UUID `d52b47bc-2dea-42c4-b26d-20252fceeeb3`）。
  - AiPod 在 App 内直接建立经典蓝牙 SPP Socket，无需断开音乐播放即可 0.5 秒秒连，且同一条链路同时承载 Mate 控制指令与 F048 `0x55AA` 实时/板载录音流；若 SPP 建连失败再自动回退 BLE GATT（`0000fdb3 / ff17 / ff18`）。
  - **分帧坑位绕过**：F048 会在同一通知通道夹杂 `55 AA … A5 5A` 扩展帧与 Mate 控制帧，接收层必须采用「先剥离 `0x55AA` 扩展帧、剩余字节再送 Mate 解析器」的两级分流，避免粘包错帧。

### 2. 纯离线语音识别：绕过小米纯云端 ASR 与国行 Google Flag 封锁
- **限制 A（国产 ROM 默认 ASR）**：在小米 HyperOS 上调用 Android 标准 `SpeechRecognizer`，系统默认指向 `com.xiaomi.mibrain.speech.asr.AsrService`，实测为纯云端引擎，弱网/离线时高频报「网络超时 / 客户端错误」，也无法接入 `AudioPlaybackCapture` 内录音频流。
- **限制 B（Google 官方离线语音）**：在国行 HyperOS 实机 `logcat` 证实，即使从 Play 商店安装了「Google 语音识别与合成（`com.google.android.tts`）」，Google 服务端 Phenotype flag 仍会在非 GMS 认证国行机型上禁用第三方调用（日志原话：`SpeechRecognizer#onCheckRecognitionSupport disabled via flag`、`onTriggerModelDownload disabled via flag. Noop.`），调用 `startListening` 静默无回调；且 Android 16 上 Google 主应用不再对外导出 `RecognitionService`。Google 翻译 App 自身能离线高准确率识别，是因为它直接调用了安装包内私有封装的 C++ SODA 库，不对外开放。
- **为什么这么做 & 怎么绕过**：
  - **彻底摆脱系统 ASR**：直接将开源原生推理库 `sherpa-onnx`（ONNX Runtime C++）编译进 App，直接采集 `AudioRecord` 16kHz PCM 流在本地推理，做到**飞行模式下也能 100% 运行**。
  - **高精度平替**：相比流式 Zipformer，引入 **SenseVoice-Small（230 MB）+ Silero VAD 智能断句**，大幅提升中/英/日/韩/粤多语种识别准确率与标点质量，成为国内免 Google 环境的最佳端侧方案。
  - **防卡死兜底**：保留 Google 官方离线通道供海外/Pixel/完整 GMS 机型使用，同时加上 **3.5 秒检测超时**与 **4.5 秒启动超时守卫**，在国行受限机型上自动切回本地已下载的 ONNX 模型，绝不挂死。

### 3. 系统声音内录（YouTube / 线上会议）与通话录音的 Android 系统边界
- **限制**：
  - **为什么必须弹「共享屏幕/投屏」授权框**：Android 10+ 强制规定只有通过 `MediaProjection` 才能创建 `AudioPlaybackCaptureConfiguration` 捕获其他 App 音频，系统安全弹窗文案固定为「开始录制或投射」，第三方 App 无法静默跳过。
  - **不能捕获 `USAGE_VOICE_COMMUNICATION`**：将 `AudioAttributes.USAGE_VOICE_COMMUNICATION` 传入 `AudioPlaybackCaptureConfiguration` 会直接触发 `IllegalArgumentException`，导致捕获会话在几十毫秒内崩溃。
  - **蜂窝通话下行与受保护 App**：Android 10+ 出于合规禁止普通 App 直接录制运营商电话下行音频（`VOICE_CALL`），且部分 App（如微信语音/银行类）会通过清单声明 `allowAudioPlaybackCapture="false"` 主动屏蔽内录。
- **为什么这么做 & 怎么绕过**：
  - 严格限定捕获用途为合法的 `USAGE_MEDIA`、`USAGE_GAME`、`USAGE_UNKNOWN`，并显式调用 **`excludeUid(Process.myUid())`** 排除 AiPod 自身 TTS 译文播报声，实现戴耳机听 YouTube / 播客 / 线上会议的 **100% 零回声全双工实时同传**。
  - 在前台服务 `PlaybackCaptureService` 中持久化复用已授权的 `MediaProjection` 实例，分屏或连续切场景时不必反复重新点投屏弹窗。
  - 通话与受保护音频场景提供「麦克风采集 + 实时转写」作为通用兜底（FIIL F048 则可利用耳机独立硬件录音绕开手机侧通话限制）。

### 4. 多品牌蓝牙耳机兼容边界：为什么拆出「分耳机专属配置页」
- **限制**：
  - 非 FIIL 耳机（如山水 Sansui、Sony、AirPods、小米、漫步者等）均使用各厂商私有蓝牙控制协议，第三方 App 无法操控它们的降噪模式、触控按键或硬件 EQ。
  - Android 仅提供标准整机电量接口（HFP `AT+IPHONEACCEV` / BLE BAS `0x180F`），许多耳机只在自家 App 里走私有协议上报「左耳 / 右耳 / 充电盒」三电量，部分耳机甚至不向系统标准接口上报任何电量。
- **为什么这么做 & 怎么绕过**：
  - 早期把所有耳机塞进 FIIL 4-Tab 界面会导致第三方耳机出现大量点不动/不生效的假开关，且切耳机时容易残留旧设备三环电量。
  - v1.2.0 起通过 **`HeadsetProfile`** 自动识别设备并切换专属配置页：非 FIIL 耳机自动进入**精简 3-Tab（主页 / 录音 / 设置）**，彻底隐藏无效的 FIIL 私有项；断开/切换时全量清空旧状态杜绝串台；同时监听 `ACTION_BATTERY_LEVEL_CHANGED` 广播 + 延迟复读 `getBatteryLevel()` + 标准 BLE BAS（`0x180F/0x2A19`）轻量兜底，读不到就诚实显示「未上报」。
  - 通用耳机主页的播控与音量条底层走 Android 标准 `AudioManager`，音效入口直接拉起系统自带的均衡器/杜比音效面板（`ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL`），确保展示的每一个按钮都 **100% 真实生效**。

### 5. FIIL GS Links (F048) 硬件固件限制与原厂停服替代
- **限制**：
  - **蓝牙畅连（Multipoint）与录音/LDAC 互斥**：F048 固件不允许开启双设备畅连时启动蓝牙录音，会直接返回拒绝码 `status=7`。
  - **原厂云端停摆**：官方 FIIL+ 云端转写与激活服务已不可用。
  - **LDAC 激活位**：F048 的 LDAC 属于芯片侧加密签名校验功能，原厂服务器关闭后未激活设备无法获取合法授权。
- **为什么这么做 & 怎么绕过**：
  - 遇到 `status=7` 拒绝码时在界面明确提示先关闭「蓝牙畅连」；
  - 用 **本地 ONNX 离线转写 + 用户自带 Key 的多云端大模型（通义千问 / 豆包 / Gemini / OpenAI）** 彻底替代停服云端，零月费、隐私可控；
  - 对 LDAC 保持合规透明说明（未激活自动使用 AAC/SBC 稳定连接），不提供任何破坏或规避厂商授权校验的功能。

### 6. 双向同声传译准确率 & 多模型接口差异处理
- **双向同传零精度损失**：不依赖容易掉识别率的多语种盲猜开关，底层继续使用高精度中英双语模型（SenseVoice-Small / Sherpa 双语）出字，译前做毫秒级中/英字符比例判定，动态分发到双方向 ML Kit 离线翻译器与对应语种 TTS。
- **国内大模型音频兼容**：阿里云 `qwen-omni-turbo` 要求 `data:audio/wav;base64,...` Data URL 且原始音频 ≤ 10 MB；火山豆包 Ark 与 `qwen-plus` 为纯文本对话接口。AiPod 会自动判断文件格式与大小——满足条件直接多模态音频直传，否则自动先走本机离线转写生成逐字稿，再送交大模型生成结构化会议纪要，国内直连无需代理。

### 7. APK 体积控制与离线模型分发
- **限制**：全 ABI 原生库通用包约 208 MB，若将多套语音模型直接打进 APK 会超过 700 MB。
- **工程取舍**：发布页默认提供仅约 **58 MB** 的 `arm64-v8a` 瘦身包（覆盖几乎所有近 6 年主流安卓手机），语音识别与翻译模型统一交由「离线模型中心」按需下载、本地存储统计与一键清理。

---

## 快速安装

1. 前往 [Releases](https://github.com/bjmingyang/AiPod/releases) 下载最新版 **`AiPod-v1.2.0-arm64-v8a-release.apk`**（约 58 MB，支持直接覆盖升级旧版本）。
2. 安装后授予「附近设备（蓝牙）」与「麦克风」权限。
3. 打开 **「同声传译 → 模型管理」**（或 **「设置 → 离线模型中心」**），推荐一键下载 **SenseVoice-Small 高精度（230 MB）** 并点击 **「启用」**，即可体验高精度纯离线同传与实时转写。
4. 如需自动生成会议纪要，在 **「设置 → AI 转写与摘要模型配置」** 填入自己的通义千问 / 豆包 / Gemini / OpenAI API Key 即可（仅保存在本机）。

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
- [k2-fsa/sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) — 端侧纯离线语音识别引擎（SenseVoice / Zipformer / Silero VAD）
