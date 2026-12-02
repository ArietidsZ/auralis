# v4.1 native inference seam (draft)

The active model index still installs the existing CPU preview. Its legacy STQ transform remains
valid only there. `mt-hymt3.json` is a separately indexed, **unverified** Hy-MT3-1.8B candidate.
It records the pinned Tencent model source and documented language names; these are upstream
capabilities, not languages qualified in Auralis. No draft hash, size or converted weights have
been fabricated. Variant artifact paths, once known, refer to the files declared by that manifest.

The shared contract is data, not an executable cross-platform engine. The prompt builders resolve
the target ID to a documented full name and produce one user message, without a system turn.
A platform backend must apply the pinned upstream tokenizer's Jinja chat template with generation
prompt enabled, then use the declared sampler settings. The legacy prompt and tokenizer remain
isolated to the preview. No raw-text output or identity fallback is synthesized.

- **iOS:** `AppleNativeInferencePlan` reserves Apple MLX Swift / Metal unified memory for
  autoregressive and dynamic stages (including the code-predictor). Core ML / ANE is offered
  only for an exact, fixed-shape subgraph previously admitted by native device evidence.
  These are separate adapters; MLX owns its tensors/buffers. Core ML must not become a hidden
  dynamic-path or CPU substitute.
- **Android:** `AndroidNativeInferencePlan` keeps Qualcomm QNN / Hexagon HTP, MediaTek NeuroPilot,
  and GPU variants separate. An Android adapter can partition HTP-supported subgraphs and use
  Adreno's OpenCL/Vulkan path for unsupported segments or a GPU-only fallback. The plan exposes
  both GPU APIs separately. The device probe, compiled artifacts, native resource lifetime and
  any tensor transfer policy belong to Android, not `shared/`.

The planners only expose candidate routes and are not wired to the shipping runtime. No vendor SDKs,
weights, app model defaults or verified manifests change in this scaffold. Before any route is enabled,
require pinned artifact and tokenizer bytes, supported firmware/device/runtime combinations, correct
translation and cancellation, and quality/performance/thermal/memory acceptance on physical devices.
In particular, record process peak RSS, GPU-driver allocation and system memory independently on Android.
