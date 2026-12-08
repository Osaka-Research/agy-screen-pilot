# Agy Screen Pilot

Floating Android UI automation pilot powered by Android's Accessibility Service, inline voice input, and a local Termux `agy` vision bridge.

## How It Works

1. **Overlay & Voice Control**: Enter a task via text or inline voice directly from the floating Android overlay.
2. **Screen Capture + UI Tree**: On each step, `ScreenPilotAccessibilityService` briefly hides the overlay, captures a screenshot, extracts normalized (`0..1000`) Accessibility UI nodes, and sends both to the local bridge.
3. **Structured Action Decision**: The local Node.js bridge (`bridge/server.mjs` on `127.0.0.1:4789`) invokes the local `agy` CLI with a strict JSON schema and returns the next normalized gesture.
4. **Gesture Execution**: The Accessibility Service executes the action and repeats up to 35 steps until the task finishes (`done`) or the user stops it.

## Supported Actions

| Action | Description |
| :--- | :--- |
| `tap` | Tap at normalized `(x, y)` coordinates (`0..1000`) |
| `long_press` | Long press at `(x, y)` for `durationMs` |
| `swipe` | Swipe from `(x, y)` to `(x2, y2)` over `durationMs` |
| `type` | Input `text` into the focused/target field |
| `home` / `back` / `recents` | System navigation actions |
| `open_app` | Launch an app by `packageName` |
| `wait` | Pause briefly for UI transitions/loading |
| `done` / `ask_user` | Complete the task or pause for user input |

## Project Structure

```text
app/src/main/java/com/agy/screenpilot/
  MainActivity.kt                     # Bridge config, model picker, permissions, overlay toggle
  ScreenPilotAccessibilityService.kt  # Screenshot capture, UI tree extraction, gesture execution loop
  OverlayController.kt                # Floating control overlay
  InlineVoiceListener.kt              # On-device voice-to-task listener
  BridgeClient.kt                     # HTTP client for local Termux bridge
  Prefs.kt                            # Bridge URL & model preferences
bridge/
  server.mjs                          # Local HTTP bridge (127.0.0.1:4789) -> agy CLI
  server.test.mjs                     # Bridge unit tests
```

## Setup & Usage

### 1. Start the Local Bridge (Termux)

Requires Node.js and `agy` CLI installed in Termux:

```bash
node bridge/server.mjs
```

Optional environment variables:
- `PILOT_BRIDGE_HOST` (default: `127.0.0.1`)
- `PILOT_BRIDGE_PORT` (default: `4789`)
- `PILOT_MODEL` (default: `gemini-4-hydrogen-medium`)
- `PILOT_AGY_BIN` (default: `agy`)

Run bridge tests:

```bash
node --test bridge/server.test.mjs
```

### 2. Build the Android APK

Requires Android SDK (`compileSdk 34`, `minSdk 30`) and JDK 17:

```bash
gradle assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

### 3. Enable Permissions on Android

Open **Agy Screen Pilot** and grant:
1. **Display over other apps** (floating overlay)
2. **Accessibility Service** (screen capture, UI tree, and gesture dispatch)
3. **Microphone** (optional, for inline voice commands)

Confirm the bridge URL (`http://127.0.0.1:4789`), pick a model, and toggle the overlay on.
