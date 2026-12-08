<div align="center">

# Agy Screen Pilot

**Turn natural language or voice into autonomous Android UI gestures — running locally on your phone with zero root and zero ADB cable.**

[![Platform](https://img.shields.io/badge/Android-11%2B%20(API%2030)-3DDC84?logo=android&logoColor=white)](https://github.com/Osaka-Research/agy-screen-pilot)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9.24-7F52FF?logo=kotlin&logoColor=white)](https://github.com/Osaka-Research/agy-screen-pilot)
[![Node.js](https://img.shields.io/badge/Bridge-Node.js%20(Zero%20Deps)-339933?logo=node.js&logoColor=white)](https://github.com/Osaka-Research/agy-screen-pilot)
[![Stars](https://img.shields.io/github/stars/Osaka-Research/agy-screen-pilot?style=social)](https://github.com/Osaka-Research/agy-screen-pilot)

[Quick Start](#quick-start) · [How It Works](#how-it-works) · [Features](#features) · [Supported Actions](#supported-actions) · [Bridge API & Config](#bridge-api--configuration)

</div>

---

```mermaid
flowchart LR
    U["Voice / Text Task\n(Floating Overlay)"] --> S["Accessibility Service\nHide Overlay + Screenshot + UI Tree"]
    S -->|"POST /api/step\n(127.0.0.1:4789)"| B["Local Termux Bridge\nbridge/server.mjs"]
    B -->|"Strict JSON Schema"| A["agy CLI\n(Gemini Vision Model)"]
    A -->|"Normalized Action\n(0..1000 coords)"| B
    B --> S
    S -->|"Tap / Swipe / Type / Open App"| D["Android Screen"]
    D -->|"Next Step (up to 35)"| S
```

## Why Agy Screen Pilot?

Most Android AI automation demos require a tethered laptop, ADB debugging over USB, cloud screen-streaming servers, or root access. **Agy Screen Pilot** runs the entire loop on-device: a lightweight Kotlin Accessibility Service + floating overlay talking to a zero-dependency Node.js bridge in Termux.

| Capability | Typical ADB / Desktop Agents | Agy Screen Pilot |
| :--- | :--- | :--- |
| **Laptop / USB ADB required** | Yes | **No** (runs standalone on Android + Termux) |
| **Root access required** | Often | **No** (standard Accessibility Service) |
| **Input method** | Terminal only | **Floating overlay + inline voice** |
| **Screen understanding** | Screenshot only | **Clean screenshot + Accessibility UI tree** |
| **Bridge dependencies** | Heavy Python/Playwright stack | **Zero-dependency `node:http` server** |
| **Action output safety** | Fragile regex parsing | **Strict JSON schema + coordinate clamping** |

## Features

- **Clean Screenshot Capture**: Briefly hides the floating overlay (`140ms`) before capturing each frame so the vision model sees the unobstructed app underneath.
- **Hybrid Vision + UI Tree Context**: Sends both the screenshot and up to 60 normalized (`0..1000`) Accessibility nodes (`text`, `desc`, `clickable`, `editable`, center coordinates) for accurate clicks even on small buttons.
- **Inline Voice Control**: Speak a task directly into the floating overlay via `InlineVoiceListener` with live partial transcription.
- **Strict Structured Gestures**: `bridge/server.mjs` enforces an `ACTION_SCHEMA` via `--json-schema` and clamps all coordinates to `0..1000` before dispatching back to Android.
- **Switchable Models on the Fly**: Pick your Gemini model directly in `MainActivity` (`Prefs.kt`) without restarting the bridge.
- **Zero-Dependency Local Bridge**: Pure Node.js standard library (`node:http`, `node:child_process`, `node:fs/promises`) with built-in unit tests (`node --test`).

## Quick Start

### 1. Clone and Start the Local Bridge (Termux)

Requires **Node.js** and the **`agy` CLI** installed in Termux:

```bash
git clone https://github.com/Osaka-Research/agy-screen-pilot.git
cd agy-screen-pilot
node bridge/server.mjs
```

Verify the bridge is live:

```bash
curl http://127.0.0.1:4789/health
# {"ok":true,"agyAvailable":true,"agyVersion":"...","defaultModel":"gemini-4-hydrogen-medium"}
```

Run the bridge test suite:

```bash
node --test bridge/server.test.mjs
```

### 2. Build and Install the Android APK

Requires Android SDK (`compileSdk 34`, `minSdk 30` / Android 11+) and JDK 17:

```bash
gradle assembleDebug
```

Install `app/build/outputs/apk/debug/app-debug.apk` on your phone.

### 3. Grant Permissions and Launch the Overlay

Open **Agy Screen Pilot** and enable:
1. **Display over other apps** — shows the floating task bar over any app.
2. **Accessibility Service** — captures screenshots, reads UI nodes, and dispatches gestures.
3. **Microphone** *(optional)* — enables inline voice commands.

Confirm the bridge URL (`http://127.0.0.1:4789`), choose a model, and toggle the floating overlay on.

## How It Works

1. You type or speak a task in the floating overlay (for example, *"Open YouTube and search lo-fi beats"*).
2. `ScreenPilotAccessibilityService` runs an execution loop (up to `35` steps):
   - Hides the overlay briefly, captures a screenshot, and extracts visible Accessibility nodes.
   - Posts the screenshot, UI nodes, foreground package, screen dimensions, and recent step history to `POST /api/step`.
   - Receives a single normalized JSON action and dispatches the native Android gesture (`GestureDescription` / global actions / text input / app launch).
3. The loop stops automatically when the model returns `done`, `ask_user`, or when you tap **Stop** on the overlay.

## Supported Actions

| Action | Parameters | Behavior |
| :--- | :--- | :--- |
| `tap` | `x`, `y` | Single tap at normalized `(0..1000)` coordinates |
| `long_press` | `x`, `y`, `durationMs` | Press and hold (default `700ms`) |
| `swipe` | `x`, `y`, `x2`, `y2`, `durationMs` | Drag/scroll gesture between two points |
| `type` | `x`, `y`, `text` | Focus target field and input text (up to 500 chars) |
| `open_app` | `packageName` | Launch an installed app directly by package name |
| `home` / `back` / `recents` | — | Android system navigation actions |
| `wait` | `durationMs` | Wait for UI loading or transitions |
| `done` / `ask_user` | `reason` | Finish task or halt when human input/CAPTCHA is required |

## Bridge API & Configuration

### HTTP Endpoints

| Method & Path | Purpose |
| :--- | :--- |
| `GET /health` | Checks bridge status, `agy` CLI availability, version, and default model |
| `POST /api/step` | Accepts screenshot + UI nodes + task history and returns the next structured gesture JSON |

### Environment Variables

| Variable | Default | Description |
| :--- | :--- | :--- |
| `PILOT_BRIDGE_HOST` | `127.0.0.1` | Bind address for the local HTTP bridge |
| `PILOT_BRIDGE_PORT` | `4789` | Listening port for the bridge |
| `PILOT_MODEL` | `gemini-4-hydrogen-medium` | Default model if not specified by the app |
| `PILOT_AGY_BIN` | `agy` | Path or binary name for the `agy` CLI |

## Project Structure

```text
app/src/main/java/com/agy/screenpilot/
├── MainActivity.kt                     # Bridge settings, model selector, permissions, overlay toggle
├── ScreenPilotAccessibilityService.kt  # Screenshot + UI tree capture and 35-step gesture loop
├── OverlayController.kt                # Floating control bar over other apps
├── InlineVoiceListener.kt              # On-device speech-to-task listener
├── BridgeClient.kt                     # OkHttp client for /health and /api/step
└── Prefs.kt                            # SharedPreferences for bridge URL and model
bridge/
├── server.mjs                          # Zero-dependency local HTTP bridge -> agy CLI
└── server.test.mjs                     # Unit tests for parsing, normalization, and endpoints
```

---

If this project is useful for your Android automation workflows, consider starring the repository so others can find it.
