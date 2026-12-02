# Auralis 端侧离线方言传译路线图（v4.1）

> **v0.1.0-preview.1 未完成下文一期目标。** 当前预览仍是 CPU 上的 `Hy-MT1.5` STQ 与 ONNX Runtime 草稿栈，尚未切换到各平台原生最优加速框架与 `Hy-MT3-1.8B`。本文为修订后的演进路线（保留原文件路径以维持历史链接兼容）。
> `shared/model-manifests/mt-hymt3.json` 是独立草稿候选。平台选择器只规划可能的分发路径；没有 SDK 实现、验证通过的产物或自动切换。安装与运行仍走原有预览清单。

- 日期：2026-12-02（**v4.1 · 各平台原生最优加速框架 + Hy-MT3-1.8B + 收敛定位**）
- 适用分支：`main`
- 核心工程原则：**只共享契约（`shared/`），绝不为了跨平台通用性牺牲端侧执行效率。**

---

## 0. 定位复盘与一句话结论

截至 2026-12，端侧音频/多模态开源生态已出现若干成熟单项工具：
- 底层移动推理 SDK：[`k2-fsa/sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx)
- Android 离线多模型 TTS 与声音克隆：[`Renakoni/VoiceBag`](https://github.com/Renakoni/VoiceBag)（已在骁龙真机验证 Hexagon HTP NPU + GPU 异构加速）
- iOS/Android 离线多模态对话应用：[`OpenBMB/MiniCPM-V-Apps`](https://github.com/OpenBMB/MiniCPM-V-Apps)

但开源生态仍缺少一款**同时覆盖 Android 与 iOS、全离线、低延迟、专注中文方言与多语「面对面双向语音互译（ASR → MT → TTS）」并支持可选端侧零样本声音克隆**的原生应用。

因此，Auralis **放弃「向 Viaim 纪要耳机做功能平齐」的宽泛定位**（不再追会议纪要、录音库、通用聊天、通话双轨等外延能力），将产品边界收敛到唯一明确差异化的主场：
> **无网环境下，两人在 Android / iOS 设备上各说方言或多语，直接调用本机芯片原生最优加速框架完成实时双向语音互译，并可选保持原说话人音色。**

---

## 1. 核心架构原则：各平台原生最优加速矩阵

**禁止**为了“一套推理代码通吃双端”而把 iOS 强绑在 `onnxruntime` / `llama.cpp` 上，也**禁止**把高通骁龙 / 联发科天玑旗舰 NPU 强压回通用 CPU 或最低公约数 GPU 后端。

- **跨平台共享层（`shared/`）**：仅共享方言目录、会话状态机、提示词契约、以及**按平台/SoC 区分产物变体的模型清单 Schema**（例如 `ios-mlx`、`ios-coreml-ane`、`android-qnn-htp`、`android-neuropilot`、`android-gpu-fallback`）。
- **推理执行层（平台独占，零通用性折损）**：每个目标平台和旗舰芯片族直接编译/调用该硬件原生最高效的推理框架与原生量化权重格式。

| 目标平台 / 芯片族 | 自回归解码（Hy-MT3-1.8B / ASR LM / TTS Talker） | 固定形状声学块（ASR 编码器 / VAD / Vocoder） | 原生权重格式 | 明确淘汰的通用妥协 |
|---|---|---|---|---|
| **iOS / Apple Silicon**（A17 Pro / A18 / A19 / M 系列） | **Apple `mlx-swift`**（`mlx-swift-lm` / `mlx-audio-swift`，Metal 统一内存零拷贝 + 原生 4-bit/8-bit 算子） | **Apple CoreML（`.mlpackage` → ANE 神经引擎）**（仅下沉真机实测 ANE 优于 GPU 的固定形状子图；动态 `code-predictor` 留给 MLX Metal） | MLX 4-bit/8-bit（如 `Hy-MT3-1.8B` MLX-4bit 约 **961 MiB**）+ CoreML `.mlpackage` | 迁移完成后在 iOS 端**彻底移除 `onnxruntime` 与 `llama.cpp`**（同步消除 ORT SwiftPM 供应链依赖） |
| **Android · 高通骁龙旗舰**（8 Gen 3 / 8 Elite / 8 Elite Gen 5，Hexagon HTP + Adreno） | **Qualcomm QAIRT / QNN（Hexagon HTP）+ Genie**（prefill 与通过质量门的 w4a16/int8 图）；若单步自回归 decode 受 FastRPC 跨核开销拖累，动态步直接走 **Adreno 原生 OpenCL / Vulkan**（`MNN-OpenCL` / `LiteRT-LM` Adreno GPU / `ggml-vulkan`） | **Qualcomm QNN / Hexagon HTP NPU**（配合编译后 context cache 复用；`VoiceBag` 骁龙实测 HTP+GPU 异构可将 `Qwen3-TTS-0.6B` 长句 RTF 压至 `0.707`，声学段降耗 36%–49%） | QNN 序列化上下文（w4a16 / int8）+ Adreno GPU 原生量化权重（如已于 Galaxy S26 SM8850 验证的 `litertlm` / OpenCL 权重） | 不把骁龙强降为纯 CPU 或忽略 Hexagon HTP 的通用单后端 |
| **Android · 联发科天玑旗舰**（Dimensity 9300 / 9400 / 9500，APU + Immortalis） | **MediaTek NeuroPilot SDK（APU `.dla` / LiteRT NeuroPilot Delegate / ExecuTorch MediaTek 后端）** + **Mali 原生 Vulkan/OpenCL** 动态步协同 | **MediaTek NeuroPilot APU NPU** | NeuroPilot `.dla` / int8-w4 原生图 | 不把天玑当成“无 NPU 的通用 ARM 设备” |
| **Android · 其他 ARM64**（Pixel Tensor / Exynos / 中端机，**仅作诚实降级兼容层**） | **LiteRT-LM GPU（OpenCL/Vulkan/WebGPU）** 或 **MNN / `llama.cpp` Vulkan + ARMv9 SME/KleidiAI** | LiteRT GPU / XNNPACK | 标准 GGUF / `.litertlm` | 仅保兼容底线，**绝不得反向约束 iOS 与骁龙/天玑旗舰架构** |

> **关键实测边界**：
> 1. **iOS CoreML 边界**：前期本仓库已实测发现未适配的 CoreML `code-predictor` 慢于 CPU 且存在数值差异；因此 iOS 明确分工——**固定形状声学编码/Vocoder/VAD 走 CoreML ANE，自回归 KV-cache 解码（MT / ASR-LM / TTS Talker & Code Predictor）全部走 `mlx-swift` Metal**。
> 2. **骁龙 HTP vs Adreno 边界**：Hexagon HTP 在 prefill、声学编码与 Vocoder 上优势巨大，但部分模型的逐 token decode 受 FastRPC（`libcdsprpc.so`）往返与静态 w4a16 约束影响，可能反而不如 Adreno OpenCL/Vulkan 稳定；因此按**算子分块真机实测 TPS/RTF/温控**决定每段放 HTP 还是 Adreno GPU，不搞教条式一刀切。
> 3. **不养私有 CPU-only 量化分叉**：高效率来自平台原生硬件框架（MLX Metal、QNN Hexagon HTP、NeuroPilot APU、Adreno OpenCL），不来自维护未合入的 CPU-only STQ 1.25-bit `llama.cpp` 私有分叉（[`ggml-org/llama.cpp#22836`](https://github.com/ggml-org/llama.cpp/pull/22836) 截至 2026-12-02 仍未合入主干且仅面向 ARM NEON CPU）。

---

## 2. 模型栈选型（ASR / MT / TTS）

### 2.1 D1 — ASR

候选对打：**Qwen3-ASR-0.6B**（50+ 语与方言，MLX 4-bit / QNN-HTP 友好）↔ **Fun-ASR-Nano-2512（~0.8B）**；禁止以 Zipformer / SenseVoice 冒充。

### 2.2 D2 — MT（v4.x：Hy-MT2 → Hy-MT3-1.8B）

| 项 | 内容 |
|---|---|
| 模型家族 | **Hy-MT3-1.8B**（Apache-2.0，[arXiv:2611.27673](https://arxiv.org/abs/2611.27673)）；支持语言从 Hy-MT2 的 38 语扩至 **102 语**；Table 3 的同规模对比：Hy-MT2-1.8B → Hy-MT3-1.8B，WildMTBench-202611 文本翻译得分 **76.91 → 84.45**。Table 5b 的误译、漏译/增译和指令错误分别下降 **43% / 74% / 40%**，比较的是两代 **30B-A3B**，不代表 1.8B 或端侧语音链路 |
| 质量基线（论文 Table 8，TransRubric） | 1.8B 小模型对激进量化敏感；官方 `Q4_K_M` 相对 BF16 掉点很小：FLORES-200 33 语 **82.44 → 81.16**、低资源 **75.44 → 72.89**、WildMTBench **84.45 → 83.89**、HardMTBench **76.44 → 76.01**、IFMTBench **68.34 → 66.01** |
| 各平台原生最优产物 | **iOS**：MLX 4-bit（约 **961 MiB**，如 `Hy-MT3-1.8B-MLX-4bit` 格式，直接从官方 `tencent/Hy-MT3-1.8B` 量化并固定校验和）；<br>**Android 骁龙**：Qualcomm QNN/Genie w4a16 编译图或 Adreno GPU 原生包（如已验证 SM8850 的 `litert-community/Hy-MT3-1.8B` / `MNN-OpenCL`）；<br>**Android 天玑**：NeuroPilot 编译图 / Mali GPU；<br>**Android 降级兼容**：官方 [`tencent/Hy-MT3-1.8B-GGUF`](https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF) `Q4_K_M`（`1,286.0 MiB`）或通过自测的 imatrix 紧凑档 |
| 提示词与采样契约 | 单轮 user prompt（无默认 system prompt，必须用语言全称而非语言码，原生 chat template 走 Jinja）；官方 1.8B 推荐 `temperature=0.7`、`top_p=0.6`、`top_k=20`、`repetition_penalty=1.05` |

### 2.3 D3 — TTS / 零样本声音克隆

**Qwen3-TTS-0.6B** 主路径（iOS 走 `mlx-audio-swift` Metal + CoreML ANE Vocoder；Android 骁龙走 **Hexagon HTP NPU + Adreno GPU 异构**，参考 `VoiceBag` 已验证的低 RTF 路径；天玑走 NeuroPilot + Mali GPU）；禁以 Piper 充当推荐。

---

## 3. Must / Should / Could / Won't

| 优先级 | 内容 |
|---|---|
| **Must** | 各平台原生最优推理落地（iOS `mlx-swift` + CoreML ANE；Android 骁龙 QNN/HTP + Adreno GPU）；`face_to_face` 双向互译；全离线 `ASR → Hy-MT3-1.8B → Qwen3-TTS`；零样本声音克隆闭环；真机质量/p95 延迟/功耗/温控过门 |
| **Should** | 天玑 NeuroPilot APU 专属编译与真机验证；方言/术语热词注入（直接复用 Hy-MT3 原生术语约束提示）；Android 通用 GPU 兼容层 |
| **Could** | 单向听译模式；实时双语字幕叠加 |
| **Won't** | 为跨端通用性牺牲原生效率的单一运行时、Viaim 会议纪要全家桶、录音库管理、真通话双轨录音、私有 CPU-only STQ 分叉、Opus-MT / Piper 主推 |

---

## 4. 阶段顺序

0. **双平台原生基准 PoC（并行，互不牵制）**：
   - **iOS**：`mlx-swift` + `mlx-audio-swift` 实测 `Qwen3-ASR` + `Hy-MT3-1.8B`（MLX-4bit）+ `Qwen3-TTS`（Metal Talker + CoreML ANE Vocoder）真机延迟/内存/Jetsam 峰值；
   - **Android 骁龙**：QNN/Hexagon HTP + Adreno GPU（OpenCL/Vulkan/LiteRT）实测同三段链路 RTF、context cache 与温控。
1. 扩展 `shared/model-manifests/` schema 支持 per-target 原生变体（`ios-mlx` / `ios-coreml-ane` / `android-qnn-htp` / `android-neuropilot` / `android-gpu-fallback`），淘汰 `Hy-MT1.5` STQ 42→43 草稿包。
2. iOS 彻底切到 `mlx-swift` + CoreML ANE 并移除 `onnxruntime` / `llama.cpp`；Android 骁龙上线 QNN HTP + Adreno 异构后端。
3. 真机端到端验收过门（质量、p95、发热、内存），manifest 升至 `verified`。
4. `face_to_face` 双向体验打磨、声音克隆与术语约束闭环。
5. 补齐天玑 NeuroPilot APU 专属后端。

---

## 5. Android 诚实边界

麦克风面对面与单向听译 **绿** · PlaybackCapture **黄** · 真通话双轨 **红（不做）**。

---

## 6. 成功定义

> 无网、两人在各自手机上说方言或多语：iOS 走 **Apple MLX Swift + CoreML ANE**、Android 骁龙走 **Qualcomm QNN/Hexagon HTP + Adreno GPU**、天玑走 **NeuroPilot APU**——以各平台原生最优算力完成 `ASR → Hy-MT3-1.8B → Qwen3-TTS` 双向流畅互译与音色克隆，不因追求通用性而在任何一台旗舰设备上妥协速度、内存或功耗。

---

## 7. 修订记录

- v3.3：MT 锁 Hy-MT2-1.8B + 1.25bit  
- v3.4（2026-08-25）：一期 2bit+GPU；1.25bit 等 STQ-GPU；许可证改为 Apache-2.0  
- v4.0（2026-12-02）：MT 升级至 Hy-MT3-1.8B（102 语），去除 Viaim 纪要外延与私有 STQ 分叉依赖  
- **v4.1（2026-12-02）：** 确立**各平台原生最优加速原则**——不再为了跨平台通用性统一压回 `llama.cpp` / `onnxruntime`；iOS 锁定 `mlx-swift` + CoreML ANE，Android 骁龙锁定 QNN/Hexagon HTP + Adreno OpenCL/Vulkan 异构，天玑锁定 NeuroPilot APU，通用后端仅保留作低优先级兼容层。
