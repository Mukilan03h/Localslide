# LocalSlide for Android

The whole app runs on the phone. You don't need a computer, and voices never leave the device.

| Part | On the phone |
|---|---|
| Interface | The same React UI, in a WebView, served from `127.0.0.1` inside the app |
| Backend | `core/`, a Kotlin port of the Python backend with the same `/api` |
| Voice cloning | Chatterbox Turbo ONNX (q4 encoder/LM, fp16 decoder), run by a C++ loop on ONNX Runtime |
| Script writer | Gemma 4 E2B (or Qwen) GGUF through llama.cpp, with JSON-schema grammar. Cloud endpoints (NVIDIA NIM, OpenAI-compatible) also work |
| Noise removal, voice match, listening check | sherpa-onnx: DPDFNet, TitaNet, Whisper base.en |
| Watermark | Resemble's PerTh watermark on every clip, as the desktop app adds. The encoder is bundled as ONNX (9 MB), and the STFT runs in Kotlin |
| Audio | MediaCodec decodes the input and encodes the clips as AAC (m4a) |

## Requirements

- An arm64 phone running Android 9 or later.
- About 6 GB of RAM (8 GB recommended).
- Free storage for the models, which download inside the app from the Models page:
  - voice: about 0.9 GB (1.25 GB for the full-precision decoder);
  - Gemma: about 3.1 GB;
  - helpers: about 0.3 GB.
- The app keeps a foreground notification while a job runs, so long narrations survive the screen turning off.

## Speed choices

- Voice and writer threads run on the performance cores only, picked from each core's maximum clock. On big.LITTLE phones the slow cores hold every step back.
- The writer is Gemma 4 E2B at Q4_K_M. Reported phone results (llama.cpp-based apps on a mid-range 4+4-core phone) are about 5–7 tokens a second on CPU, so writing a whole deck takes a few minutes.

## Differences from the desktop app

- No MP4 export and no slide thumbnails, because they need LibreOffice. The app shows title cards in place of thumbnails, and the narrated `.pptx` is the same.
- Generation is slower than on a desktop CPU. Measured on a 4-core x86 host, it runs at roughly 1.2× real time; phones vary.
- The phone models are compressed. Voice likeness was about 0.74 against 0.80 on desktop, measured with the same test voice.

## Build

Use JDK 17 or 21, the Android SDK (platform 35, build-tools), NDK 28.2.13676358 and CMake 3.31.4.

```bash
cd frontend && npm ci && npm run build      # the web UI is packaged into the APK
cd ../android
echo "sdk.dir=/path/to/Android/sdk" > local.properties
gradle :app:assembleRelease                 # fetches sherpa-onnx, ONNX Runtime headers and llama.cpp, checks SHA-256
```

The APK is written to `app/build/outputs/apk/release/`.

Release signing reads `android/keystore.properties`. When that file is absent, the build signs with the debug key, so make your own key before you publish:

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## Development

- `gradle :core:test` runs the backend tests on the JVM. They cover deck building, re-narration, uploaded decks, text and audio maths checked against the Python output, and the tokenizer.
- `WatermarkTest` marks a speech clip through the bundled encoder. It checks that the STFT round trip is transparent (130 dB) and writes `core/build/watermarked.wav`. Resemble's detector reads that file as marked (1.0), and the mark survives AAC encoding. It matches the Python watermark to 62 dB SNR.
- `gradle :core:runDev` serves the UI from `../frontend/dist` on `http://127.0.0.1:7870/__start?k=dev`. It uses test engines, so you can work on the interface without a phone.

## Security

- The server listens on `127.0.0.1` only.
- Every request must carry the per-launch key that the app hands to its WebView, and a local Host header. Other apps on the phone therefore cannot use the API.

## Third-party code

- **sherpa-onnx** (Apache-2.0).
- **ONNX Runtime** (MIT).
- **llama.cpp** (MIT).
- **NanoHTTPD** (BSD-3).
- **PerTh watermark encoder (MIT, Resemble AI):** `app/src/main/assets/perth_encoder.onnx`, exported with `tools/export_perth_encoder.py`. Check a clip with `tools/check_watermark.py`.
- **Blank deck template:** `core/src/main/resources/localslide/blank.pptx` comes from python-pptx (MIT).
- **Models:** each keeps its own licence, shown on the Models page.
