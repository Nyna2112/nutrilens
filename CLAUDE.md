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
./gradlew test --tests com.example.executorchllamademo.InputChecksTest
./gradlew connectedCheck -PmodelPreset=stories   # instrumentation tests (needs device)
./gradlew connectedCheck -PmodelPreset=stories -Pandroid.testInstrumentationRunnerArguments.class=com.example.executorchllamademo.SanityCheck
```

- `connected*AndroidTest` tasks depend on the `pushModelFiles` task in `app/build.gradle.kts`, which downloads the preset model + tokenizer with `curl` and `adb push`es them to `/data/local/tmp/llama`. Presets: `stories` (default), `llama`, `qwen3`, `custom` (`-PcustomPteUrl=... -PcustomTokenizerUrl=...`). Use `-PskipModelDownload=true` if files are already on the device. The task shells out to `mktemp`, `curl`, `sha256sum`, so run it from Git Bash on Windows.
- `-PuseLocalAar=true` builds against `app/libs/executorch.aar` instead of Maven `org.pytorch:executorch-android:1.1.0`. QNN/Vulkan variants are commented-out dependencies in `app/build.gradle.kts`.
- Models for manual use are pushed to `/data/local/tmp/llama` (`.pte` + tokenizer) and selected in the app's settings.
- On this Windows machine, Gradle needs `JAVA_HOME="C:/Program Files/Java/jdk-20"`: Android Studio's bundled JBR is Java 25, too new for Gradle 8.11. The phone is on wireless adb; if `adb devices` lists it twice (IP and mDNS name), pass `-s <ip:port>` or set `ANDROID_SERIAL`.

Relay (`relay/`):

```bash
pip install -r relay/requirements.txt
cd relay && uvicorn relay:app --reload --port 8000     # webhook server (expose with ngrok)
cd relay && python relay.py test path/to/image.jpg "optional caption" [pick]  # hits /assess (then /food if pick given), no Meta calls
cd relay && python relay.py test-text "I had a burger and fries"         # hits /describe, no Meta calls
cd relay && python -m unittest test_relay                                # relay unit tests
```

Env vars: `VERIFY_TOKEN`, `WHATSAPP_TOKEN`, `PHONE_NUMBER_ID`, `ASSESS_URL` (default `http://localhost:8080/assess`; other endpoints use the same base URL). `relay.py` run directly starts uvicorn with `reload=True`, so editing it restarts a running relay. `AssessServer` binds to `127.0.0.1:8080` on the device, so the host reaches it through adb port forwarding (`adb forward tcp:8080 tcp:8080`).

## Architecture

### Android app
- Activities (`MainActivity`, `ModelSettingsActivity`, `SelectPresetModelActivity`, `AppSettingsActivity`, `LogsActivity`, `WelcomeActivity`) are thin hosts for Compose screens in `ui/screens/`, each backed by a ViewModel in `ui/viewmodel/`.
- `ChatViewModel` is the core: it owns the `LlmModule` (plus a map of modules for LoRA mode), model loading from `ModuleSettings` persisted via `DemoSharedPreferences`, streaming generation via `LlmCallback`, and multimodal input (images/audio for LLaVA, Gemma 3, Voxtral). Per-model prompt templates, stop tokens and special-token handling live in `PromptFormat` and `ModelType`; `BackendType` selects XNNPACK/QNN/MediaTek/Vulkan.
- `ChatViewModel` also implements `AssessModelAccessor` (`isModelReady`, `isGenerating`, `generateBlocking`). `generateBlocking` runs a generation on the ViewModel's executor and waits on a latch, with a 60s timeout, so the HTTP server can call the LLM synchronously.
- `AssessServer` (NanoHTTPD) is started/stopped by a `DisposableEffect` in `ChatScreen`, so it only runs while the chat screen is shown and needs a model loaded in the UI. Every JSON reply carries a `status` (`ok`, `choose`, `retry`, `urgent`, `refused`, `error`); see the class doc. Endpoints:
  - `GET /health`: returns `{status, model_loaded}`.
  - `POST /assess` (multipart `image`, optional `question` caption): caption safety + portion check → file size check → downsample → `InputChecks.measure` (brightness/sharpness) + `FoodClassifier.classifyDetailed` (TFLite, 192x192 uint8 input, 2024 labels) → `InputChecks.photoOutcome` decides ok / top-3 `choose` / `retry` (dark, bright, blurry). Responses include a `checks` object with the raw scores.
  - `POST /food` (JSON `{label, question}`): the user picked one of the top-3 guesses.
  - `POST /describe` (JSON `{text}`): safety → portion parse → `FoodMatcher` finds up to 3 foods (with `items` + `total`) or, with no known food, a short free LLM answer.
  - Returns 503 if no model is loaded and 429 if a generation is already in progress. The server handles one request at a time.
- **The same pure-Kotlin rules are used by the server and the in-app chat (`ChatViewModel.sendMessage`)**, and all have JVM unit tests: `SafetyFilter` (urgent / dose-diagnosis / harmful-diet refusals, the disclaimer), `FoodMatcher` (phrase match for text; exact name/alias match for classifier labels so "Apple dumpling" never gets "Apple"), `InputChecks` (photo outcome thresholds, file size, portion parsing: 0 g and >5 kg rejected, >1.5 kg flagged), `MealCalculator` (per-100 g → portion, totals). Keep the server and the app in step when changing one.
- **Health verdicts are deterministic, not LLM-generated.** `FoodPromptBuilder.buildVerdict` derives "high in calories/sugar/fat" from nutrition thresholds (and from portion kcal when known). The LLM is only asked for a one-sentence tip, and `validateTip` rejects any tip with digits, more than one sentence, 25 or more words, or words like healthy/calories/fat/sugar (in that case the tip is dropped). Keep this split when changing prompts.
- `nutrition.json` values are **per 100 g**; `portion_g` is the typical portion and `aliases` are extra names used for matching.
- The bundled food model's `__background__` score was 0 for every photo tested, so non-food photos are caught by the weak-guess threshold (`InputChecks.WEAK_GUESS_BELOW`), not the background score. The phone (Vivo) suppresses app `Log.i` output, so use the `checks` JSON instead of logcat when tuning.
- `PresetConfigManager` reads downloadable model presets from `assets/preset_models.json` (currently empty). `PresetConfigParsingTest` mirrors its parsing logic instead of calling it, so keep the two in sync.

### Relay (`relay/relay.py`)
- `POST /webhook` dedupes by message id and processes the payload in a FastAPI background task. Image messages: download the media from Meta → `/assess`. Text messages: greetings get a canned help reply; a reply of 1-3 (or a guess's name) after a `choose` goes to `/food` (pending guesses are kept per sender for 10 minutes); other text → `/describe`. `GET /webhook` does Meta's verify-token handshake. `build_reply` formats every status and always ends with the disclaimer.
- A global `request_lock` serializes calls to the phone, matching the server's single-request limit. HTTP 429/503 and connection failures are turned into user-facing WhatsApp messages.

## Notes
- `.pte`, `.aar`, `.so`, `.env`, `*.bak`, and `local.properties` are gitignored; `assess-log.txt`/`relay-log.txt` in the root are local debug logs.
- `docs/delegates/*_README.md` cover exporting models and building for each backend (XNNPACK, Qualcomm QNN, MediaTek).
