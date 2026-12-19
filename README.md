# LocalSlide

Self-narrating PowerPoint decks in your own cloned voice, made on your own computer.

Give LocalSlide a **topic** or an existing **.pptx**. It writes a script for each slide, speaks each script in your cloned voice, and returns a `.pptx` that plays and advances by itself. It can also make an MP4 of the same deck. Voice cloning uses Chatterbox Turbo, which runs on an ordinary laptop CPU.

The full specification is in [`docs/PRD.md`](docs/PRD.md). Additions and test results are in [`docs/ADDENDUM.md`](docs/ADDENDUM.md).

## What it does

- **Voice cloning with noise removal.** You record or upload 30–60 s of speech. Background noise is removed with DPDFNet-2 at 48 kHz, and you get a before/after A/B with the signal-to-noise ratio for each. A live consent sentence is then checked word by word and against the voice. As soon as the voice is saved, three sample clips are spoken in the cloned voice.
- **Choice of writer.**
  - On this computer: **Gemma 4 E2B** (the default) or Qwen 3.5 2B, through llama.cpp, with JSON-schema-constrained output.
  - **NVIDIA NIM**: hosted at `integrate.api.nvidia.com`, or your own container.
  - **Any OpenAI-compatible endpoint**: presets are provided for OpenAI, OpenRouter, Groq, Together, Ollama, LM Studio and vLLM.

  Each option can list its models and test the connection. When slide text would leave the computer, the UI says so and names the host.
- **Review before audio.** Every script can be edited, and edits autosave. The app flags repeated slides, invented-looking statistics and over-long scripts. Topic decks also have an outline editor.
- **Narration is cached per slide.** Changing one script re-records only that slide.
- **Output with checks.** The `.pptx` keeps the original design and has autoplay audio and advance timings. The optional MP4 needs LibreOffice. Exports carry an "AI-generated narration" label.

## Install

You need **64-bit Python 3.11**. LibreOffice is optional; it is used for slide previews and MP4 export.

| | Setup | Start |
|---|---|---|
| Windows | double-click `setup_windows.bat` | `start_windows.bat` |
| macOS / Linux | `./setup_mac_linux.sh` | `./start_mac_linux.sh` |

The browser opens at <http://127.0.0.1:7860>. On first run, download a voice model from the **Models** page. Next, pick a writer on the **Models** page (Gemma) or the **Settings** page (an endpoint). Finally, record your voice on the **Voices** page.

The server listens on `127.0.0.1` only. Voices, projects and models are stored in `backend/data/`; set `LOCALSLIDE_HOME` to store them elsewhere. Endpoint keys are saved with mode 600, or read from `NVIDIA_API_KEY` / `OPENAI_API_KEY`.

## Android

An Android app runs everything on the phone: voice cloning, the Gemma script writer, noise removal and checks. See [android/README.md](android/README.md).

## Developing

```sh
# backend
.venv/bin/python backend/run.py --no-browser      # API + built UI on :7860
cd backend && ../.venv/bin/python -m pytest -q    # tests

# frontend (Vite dev server proxies /api to :7860)
cd frontend && npm ci && npm run dev
npm run build                                      # writes frontend/dist, which is committed
```

| Layer | Contents |
|---|---|
| `backend/localslide/` | FastAPI app (`api.py`); a single-worker job queue with SSE progress (`jobs.py`); voice drafting and cleaning (`voices.py`, `denoise.py`); LLM providers (`llm.py`); project, deck and narration (`project.py`, `deck.py`, `narrate.py`) |
| `frontend/src/` | React 19 + Tailwind v4 |
| `frontend/src/components/reactbits/` | Animated components from [React Bits](https://reactbits.dev) |
| `frontend/src/components/ui/` | Components from [AffectUI](https://www.affectui.com), themed light |
