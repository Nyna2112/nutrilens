# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this repo is

A fork of the ExecuTorch LLM Android demo (`com.example.executorchllamademo`, Kotlin + Jetpack Compose) extended into an on-device **food/nutrition assessment** system:

1. The Android app runs an LLM via ExecuTorch (`LlmModule`) and a TFLite food classifier, and exposes them over a local HTTP server (`AssessServer`).
2. A Python FastAPI relay (`relay/`) connects the WhatsApp Cloud API to that on-device server.

## Commands

Android (run from repo root; Windows: `gradlew.bat`):

```bash
./gradlew assembleDebug                 # build APK
./gradlew installDebug                  # install on connected device/emulator
./gradlew test                          # JVM unit tests (app/src/test)
./gradlew test --tests com.example.executorchllamademo.PresetConfigParsingTest
./gradlew connectedCheck -PmodelPreset=stories   # instrumentation tests (needs device)
./gradlew connectedCheck -PmodelPreset=stories -Pandroid.testInstrumentationRunnerArguments.class=com.example.executorchllamademo.SanityCheck
```

- `connected*AndroidTest` tasks depend on the `pushModelFiles` task in `app/build.gradle.kts`, which downloads the preset model + tokenizer with `curl` and `adb push`es them to `/data/local/tmp/llama`. Presets: `stories` (default), `llama`, `qwen3`, `custom` (`-PcustomPteUrl=... -PcustomTokenizerUrl=...`). Use `-PskipModelDownload=true` if files are already on the device. The task shells out to `mktemp`, `curl`, `sha256sum`, so run it from Git Bash on Windows.
- `-PuseLocalAar=true` builds against `app/libs/executorch.aar` instead of Maven `org.pytorch:executorch-android:1.1.0`. QNN/Vulkan variants are commented-out dependencies in `app/build.gradle.kts`.
- Models for manual use are pushed to `/data/local/tmp/llama` (`.pte` + tokenizer) and selected in the app's settings.

Relay (`relay/`):

```bash
pip install -r relay/requirements.txt
cd relay && uvicorn relay:app --reload --port 8000     # webhook server (expose with ngrok)
cd relay && python relay.py test path/to/image.jpg "optional question"   # hits /assess, no Meta calls
cd relay && python relay.py test-text "I had a burger and fries"         # hits /describe, no Meta calls
```

Env vars: `VERIFY_TOKEN`, `WHATSAPP_TOKEN`, `PHONE_NUMBER_ID`, `ASSESS_URL` (default `http://localhost:8080/assess`; the `/describe` URL is derived by string-replacing `/assess`). `AssessServer` binds to `127.0.0.1:8080` on the device, so the host reaches it through adb port forwarding (`adb forward tcp:8080 tcp:8080`).

## Architecture

### Android app
- Activities (`MainActivity`, `ModelSettingsActivity`, `SelectPresetModelActivity`, `AppSettingsActivity`, `LogsActivity`, `WelcomeActivity`) are thin hosts for Compose screens in `ui/screens/`, each backed by a ViewModel in `ui/viewmodel/`.
- `ChatViewModel` is the core: it owns the `LlmModule` (plus a map of modules for LoRA mode), model loading from `ModuleSettings` persisted via `DemoSharedPreferences`, streaming generation via `LlmCallback`, and multimodal input (images/audio for LLaVA, Gemma 3, Voxtral). Per-model prompt templates, stop tokens and special-token handling live in `PromptFormat` and `ModelType`; `BackendType` selects XNNPACK/QNN/MediaTek/Vulkan.
- `ChatViewModel` also implements `AssessModelAccessor` (`isModelReady`, `isGenerating`, `generateBlocking`). `generateBlocking` runs a generation on the ViewModel's executor and waits on a latch, with a 60s timeout, so the HTTP server can call the LLM synchronously.
- `AssessServer` (NanoHTTPD) is started/stopped by a `DisposableEffect` in `ChatScreen`, so it only runs while the chat screen is shown and needs a model loaded in the UI. Endpoints:
  - `GET /health`: returns `{status, model_loaded}`.
  - `POST /assess` (multipart image): downsample → `FoodClassifier` (TFLite, 192x192 uint8 input, 2024 labels from `assets/probability-labels-en.txt`) → `NutritionRepository` lookup (`assets/nutrition.json`) → LLM tip. Returns `needs_description: true` when confidence is low (thresholds in `FoodPromptBuilder`).
  - `POST /describe` (JSON `{text}`): urgent-keyword short-circuit, then substring matching against nutrition entries, then an LLM tip.
  - Returns 503 if no model is loaded and 429 if a generation is already in progress. The server handles one request at a time.
- **Health verdicts are deterministic, not LLM-generated.** `FoodPromptBuilder.buildVerdict` derives "high in calories/sugar/fat" from nutrition thresholds. The LLM is only asked for a one-sentence tip, and `validateTip` rejects any tip with digits, more than one sentence, 25 or more words, or words like healthy/calories/fat/sugar (in that case the tip is dropped). Keep this split when changing prompts.
- The in-app food analysis (`ChatViewModel.analyzeFoodImage`) reuses the same classifier and nutrition repository.
- `PresetConfigManager` reads downloadable model presets from `assets/preset_models.json` (currently empty). `PresetConfigParsingTest` mirrors its parsing logic instead of calling it, so keep the two in sync.

### Relay (`relay/relay.py`)
- `POST /webhook` dedupes by message id and processes the payload in a FastAPI background task. Image messages: download the media from Meta → `/assess`. Text messages: greetings get a canned help reply, other text → `/describe`. `GET /webhook` does Meta's verify-token handshake.
- A global `request_lock` serializes calls to the phone, matching the server's single-request limit. HTTP 429/503 and connection failures are turned into user-facing WhatsApp messages.

## Notes
- `.pte`, `.aar`, `.so`, `.env`, `*.bak`, and `local.properties` are gitignored; `assess-log.txt`/`relay-log.txt` in the root are local debug logs.
- `docs/delegates/*_README.md` cover exporting models and building for each backend (XNNPACK, Qualcomm QNN, MediaTek).
