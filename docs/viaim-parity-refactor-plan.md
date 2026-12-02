# Auralis 端侧离线方言传译路线图（v4.0）

> **v0.1.0-preview.1 未完成下文一期目标。** 当前预览仍是 CPU 上的 `Hy-MT1.5` STQ 与 Qwen3 草稿栈，尚未切到 `Hy-MT3-1.8B + 上游 GPU` 运行时。本文为修订后的后续演进路线（保留原文件路径以维持历史链接兼容）。

- 日期：2026-12-02（**v4.0 · 升级 Hy-MT3-1.8B + 去分叉上游 GPU + 收敛定位**）
- 适用分支：`main`
- 本文焦点：**收敛差异化定位** + **升级当代端侧模型栈（Hy-MT3）**

---

## 0. 定位复盘与一句话结论

截至 2026-12，端侧音频/多模态开源生态已出现若干成熟单项工具：
- 底层移动推理 SDK：[`k2-fsa/sherpa-onnx`](https://github.com/k2-fsa/sherpa-onnx)
- Android 离线多模型 TTS 与声音克隆：[`Renakoni/VoiceBag`](https://github.com/Renakoni/VoiceBag)
- iOS/Android 离线多模态对话应用：[`OpenBMB/MiniCPM-V-Apps`](https://github.com/OpenBMB/MiniCPM-V-Apps)

但开源生态仍缺少一款**同时覆盖 Android 与 iOS、全离线、低延迟、专注中文方言与多语「面对面双向语音互译（ASR → MT → TTS）」并支持可选端侧零样本声音克隆**的原生应用。

因此，Auralis **放弃「向 Viaim 纪要耳机做功能平齐」的宽泛定位**（不再追会议纪要、录音库、通用聊天、通话双轨等外延能力），将产品边界收敛到唯一明确差异化的主场：
> **无网环境下，两人在 Android / iOS 设备上各说方言或多语，端侧 GPU 完成实时双向语音互译并可选保持原说话人音色。**

---

## 1. 硬约束与架构边界

| 项 | 决策 |
|---|---|
| 产品定位 | **全离线面对面双向方言/多语同声传译 + 可选端侧声音克隆**（Android + iOS）；不再做纪要/录音管理/通话录音全家桶 |
| 转写 ASR 族 | **Qwen3-ASR-0.6B** ↔ **Fun-ASR-Nano-2512（~0.8B）**；越小越好，禁以 SenseVoice / Zipformer 冒充 |
| **MT（v4.0 升级）** | **Hy-MT3-1.8B（Apache-2.0，102 语）**。**一期基线：官方 `Q4_K_M`（1,286 MiB）+ 上游标准 `llama.cpp` GPU（Metal / Vulkan）**；紧凑体积档待自测通过后引入（imatrix `IQ4_XS`/`IQ2_S` 或后续官方 2-bit） |
| **去私有分叉** | **停止围绕未合入的 STQ 1.25-bit `llama.cpp` 分叉（42→43 元数据改写）做长期规划**；所有推理依赖上游标准运行时（`llama.cpp` GPU、`onnxruntime` / `sherpa-onnx`、二期 LiteRT/QNN） |
| 端侧加速 | **一期手机 GPU；二期 NPU**；CPU-only 视为 degraded |
| 禁止当主推 | Zipformer / Piper / Opus-MT / 私有 CPU-only 量化分叉 |

---

## 2. 技术主路径

### 2.1 D1 — ASR

候选对打：**Fun-ASR-Nano-2512** ↔ **Qwen3-ASR-0.6B**（均约 ~0.9–1 GB 量级）。一期跑 **手机 GPU**，二期评估 NPU。

### 2.2 D2 — MT（v4.0：Hy-MT2 → Hy-MT3-1.8B）

**一期基线：`tencent/Hy-MT3-1.8B-GGUF`（`Hy-MT3-1.8B-Q4_K_M.gguf`，1,286.0 MiB）+ 上游标准 `llama.cpp` GPU（Metal / Vulkan）**  
**紧凑档（可选）：社区 imatrix 量化（`IQ4_XS` 986 MiB / `IQ2_S` 627 MiB / `IQ2_XXS` 560 MiB）或官方后续 2-bit 量化——须经真机译质与 RTF 自测过门后才纳入默认**

| 项 | 内容 |
|---|---|
| 家族与能力 | **Hy-MT3**：1.8B / 7B / 30B-A3B（MoE）；语言从 Hy-MT2 的 38 语扩展至 **102 语**；真实场景误译样本降 **43%**、漏译/增译降 **74%**、指令遵循错误降 **40%**（[arXiv:2611.27673](https://arxiv.org/abs/2611.27673)） |
| 默认尺寸 | **1.8B**（移动端不上 7B / 30B-A3B 作默认） |
| 官方 GGUF 现状（2026-12-02） | [`tencent/Hy-MT3-1.8B-GGUF`](https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF) 当前官方仅发布 **`Q4_K_M`（1,286.0 MiB）** 与 **`Q8_0`（1,820.1 MiB）**；`AngelSlim` **尚未发布 Hy-MT3 的官方 2-bit / 1.25-bit STQ 权重** |
| STQ 现状（2026-12-02） | [`ggml-org/llama.cpp#22836`](https://github.com/ggml-org/llama.cpp/pull/22836)（STQ1_0 ARM NEON）仍为 `OPEN` 未合入主干且仅面向 CPU；不再为 1.25-bit 维护私有 C++ 分叉 |
| 质量基线（论文 Table 8，TransRubric） | 1.8B 小模型对激进量化敏感；官方 **`Q4_K_M`** 相对 BF16 保持高可用：FLORES-200 33 语 **82.44 → 81.16**，低资源 **75.44 → 72.89**，WildMTBench **84.45 → 83.89**，HardMTBench **76.44 → 76.01**，IFMTBench **68.34 → 66.01** |
| 提示词与推理契约 | 单轮 user prompt（无默认 system prompt，必须用语言全称而非语言码，GGUF 走 `--jinja`）；官方 1.8B 推荐 `temperature=0.7`、`top_p=0.6`、`top_k=20`、`repetition_penalty=1.05` |
| 许可证 | **Apache-2.0** |
| 二期 NPU 候选 | 优先评估标准端侧包（如 `litert-community/Hy-MT3-1.8B` / QNN），而非非标量化分叉 |

### 2.3 D3 — TTS / 声音克隆

**Qwen3-TTS** 主路径（一期 GPU，二期 NPU，禁以 Piper 充当推荐）；工程实现上可参考 `Renakoni/VoiceBag` 在 Android 端侧 GPU/NPU 加速与语音克隆管理上的实践。

### 2.4 运行时策略

- 一期：手机 **GPU**（`onnxruntime` GPU/CoreML 实测达标路径 + 上游 `llama.cpp` Metal / Vulkan）
- 不再维护私有 `llama.cpp` STQ 分叉，直接跟踪上游稳定版本以降低 Android/iOS 构建与安全维护成本
- 二期：QNN / LiteRT / 厂商 NPU
- CPU-only 仅作降级兜底，不作发版达标声明

---

## 3. Must / Should / Could / Won't

| 优先级 | 内容 |
|---|---|
| **Must** | 真机 GPU 可听且功耗/热受控；`face_to_face` 双向互译；全离线 `ASR → Hy-MT3-1.8B（GPU）→ Qwen3-TTS`；零样本声音克隆路径 |
| **Should** | 通过自测的紧凑量化档（≤ 1 GB）降内存占用；NPU 二期；方言/专业术语热词注入（直接复用 Hy-MT3 原生术语约束提示） |
| **Could** | 单向听译模式；实时双语字幕叠加 |
| **Won't** | Viaim 会议纪要全家桶、录音库管理、真通话双轨录音、私有 CPU-only 量化分叉、Opus-MT / Piper 充当主推 |

---

## 4. 阶段顺序

0. PoC：上游标准 `llama.cpp` GPU 跑 `Hy-MT3-1.8B-Q4_K_M`（对比 `IQ4_XS` / `IQ2_S` 译质与 RTF）；ASR 双候选 GPU；Qwen3-TTS GPU  
1. 替换 `shared/model-manifests/mt.json` 与 `hymt_core` 为上游 `llama.cpp` + Hy-MT3 提示契约（告别 `Hy-MT1.5` STQ 42→43）  
2. 真机端到端引擎诚实可听（质量、p95 延迟、发热、内存过门，manifest 升至 `verified`）  
3. `face_to_face` 双向体验打磨与声音克隆闭环  
4. 术语表 / 紧凑量化档（仅在真机自测过门后切换）  
5. NPU 二期（LiteRT / QNN）  

---

## 5. Android 诚实边界

麦克风面对面与单向听译 **绿** · PlaybackCapture **黄** · 真通话双轨 **红（不做）**。

---

## 6. 成功定义

> 无网、两人在手机上各说方言或多语：端侧 GPU 上 ASR 听懂 → **Hy-MT3-1.8B（上游 GPU）** 精准译出（支持 102 语与术语约束）→ Qwen3-TTS 以目标音色自然播报；面对面双向流畅闭环。**不因未合入的 1.25-bit 分叉阻塞发版，不追会议纪要外延功能。**

---

## 7. 修订记录

- v3.3：MT 锁 Hy-MT2-1.8B + 1.25bit  
- v3.4（2026-08-25）：一期 2bit+GPU；1.25bit 等 STQ-GPU；许可证改为 Apache-2.0  
- **v4.0（2026-12-02）：** MT 升级至 **Hy-MT3-1.8B**（Apache-2.0，102 语）；放弃私有 STQ 分叉依赖，一期改为上游标准 `llama.cpp` GPU 跑官方 `Q4_K_M`（紧凑量化档经自测过门再引入）；结合 2026-12 开源生态格局，去除 Viaim 纪要平齐外延，聚焦面对面离线方言互译 + 声音克隆主场。
