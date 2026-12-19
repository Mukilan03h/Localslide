# PRD addendum: additions and measured results

This addendum adds to `PRD.md` and does not replace it.

## A1. Voice cleaning before cloning

- **Pipeline:**
  1. 70 Hz high-pass filter.
  2. DPDFNet-2 at 48 kHz (sherpa-onnx), or a spectral gate if the model is missing.
  3. Resample to 24 kHz.
  4. Trim silence, shorten pauses longer than 0.35 s, and normalise loudness.
- **Levels:** `off`, `light` (12 dB attenuation limit), `standard` (24 dB) and `strong` (40 dB).
- **Auto** chooses the level from the measured SNR:
  - 45 dB or more → `off`;
  - 32 dB or more → `light`;
  - below 32 dB → `standard`.
- **Choosing a version:** the user hears the original and the cleaned audio side by side and picks one. Both are kept.
- **Reference ordering:** Chatterbox conditions its decoder on only the first 10 s. The cleanest 15 s window is moved to the front, but only when it beats the opening window by more than a margin of 0.15.
- **Multiple speakers:** if speaker embeddings across the clip spread below 0.35 similarity, the user is warned that more than one person may be speaking.

**Measurements** (synthetic noisy reference, 6.3 dB SNR):

| Level | SNR after | Speaker match vs clean |
|---|---|---|
| light | 18.3 dB | 0.85 |
| standard | 29.5 dB | 0.74 |
| strong | 42.7 dB | 0.70 |

With realistic room noise of about 11 dB, cleaning at `standard` raised the clone's output SNR from 22.3 dB to 34.7 dB with no loss of likeness (0.768 vs 0.768). `strong` lowered likeness to 0.705, so `strong` is never chosen automatically.

## A2. Sample clips

When a voice is saved, a background job speaks three fixed lines in the cloned voice. These include a numbers line ("In 2024, about forty-two percent…"). Each clip is scored for speaker match and word errors. In end-to-end testing the matches were 0.77, 0.83 and 0.85, with 0–4.8% word errors.

## A3. Writer providers

| Provider | Notes |
|---|---|
| `local` | llama.cpp in a separate process. **Gemma 4 E2B** is the default: in a side-by-side test it stayed on-slide and accurate, at about 14 s per script on 4 CPU cores. Qwen 3.5 2B made factual slips. Output is schema-constrained JSON, using the same grammar mechanism as tool calls, so it is always valid. |
| `nim` | OpenAI-compatible, at `https://integrate.api.nvidia.com/v1` by default, or a self-hosted NIM container. |
| `openai` | Any `/v1/chat/completions` server. |

The cloud client:
- sends `response_format: json_object`, and drops it if the server rejects it;
- retries 429 and 5xx responses with backoff;
- strips `<think>` blocks and code fences before parsing;
- validates the result against the schema, and on failure sends the error back to the model once.

The UI shows when slide text leaves the computer and names the host. Voice audio never does.

## A4. Script review flags

The app flags three cases on a slide:
- a repeat of an earlier slide (C9);
- statistics, years or "studies show" claims that need a source (C2);
- a script over 300 words (C8).

## A5. End-to-end result

This run went over HTTP, with real models, on a 4-core CPU:
1. Draft cleaning (6.3 → 29.5 dB).
2. Consent check.
3. Previews (42 s).
4. Topic to outline and scripts (54 s).
5. Narration and build (149 s).

All output checks passed (pptx 1.13 MB, mp4 1.38 MB). After one script was edited, only that slide was re-narrated. The audio for the other slides was byte-identical.

## A6. Android (fully on the phone)

The phone build keeps the same UI and API.
- The backend is ported to Kotlin (`android/core`).
- Inference runs through native code: Chatterbox Turbo ONNX on ONNX Runtime, and Gemma 4 E2B on llama.cpp.
- sherpa-onnx handles denoise, speaker match and ASR.

Measured on a 4-core x86 host with the phone model files:
- Voice likeness was .72–.78 on three test lines, with word errors of 0, 0 and .21. The .21 came from number formatting.
- Gemma wrote schema-valid JSON at about 7.6 tokens a second.

Every phone clip carries the same PerTh watermark as desktop clips. Resemble's detector confirms it, including after AAC encoding. Threads are pinned to the performance cores.

MP4 export and thumbnails are left out on the phone, because they need LibreOffice. The APK has not yet been run on a physical device.
