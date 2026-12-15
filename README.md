# SkyDiveTV

Personal Google TV remote, Part 1. On launch it discovers Android TV Remote v2 devices over mDNS, pairs with the TV's displayed code, and reconnects with an Android Keystore identity. Manual IP entry is a fallback. TV operation is unverified until tested on the Thomson TV.

## Install

Download `SkyDiveTV-debug` from the latest [Build APK action](https://github.com/Pruthviraj141/skydivetv/actions/workflows/build-apk.yml), unzip it, and install `app-debug.apk` on the phone. Connect phone and TV to the same Wi-Fi. Open the app, select a TV if more than one appears, and enter the code shown on the TV. Use the controls after status says Connected. Text needs a TV text field focused.

## Python check

With the existing `.venv`, run `.venv/bin/python tools/tv_test.py` to discover, pair, and send Home and Right. Use `--host IP` if discovery fails. Test credentials stay in `~/.skydivetv` and must never be committed.

Protocol Kotlin and protobuf files adapted from [AltRemote](https://github.com/soupfly/AltRemote), MIT licensed; see `LICENSE-AltRemote`. Python test uses [androidtvremote2](https://github.com/tronikos/androidtvremote2), Apache 2.0.

## Agent Stage 1 — phone + TV companion

Download both `SkyDiveTV-debug` and `SkyDiveTV-Companion-debug` from the same successful GitHub Actions run. Unzip the artifacts. Update the phone app with `app-debug.apk` and sideload `tv-companion-debug.apk` on the Google TV using your preferred APK transfer/file manager app. Alternatively enable developer options and network debugging for installation with `adb install -r tv-companion-debug.apk`; ADB is an optional installation method, not required for ordinary remote use.

On TV open **SkyDiveTV Companion**, choose **Accessibility settings**, and manually enable **SkyDiveTV Companion**. Return to its setup screen. The service starts the endpoint; **Start / new authorization code** restarts it after Stop (stop first to regenerate a code). On the phone expand **Companion setup**, enter the full SHA-256 fingerprint shown on the TV and its six-digit code, then tap **Authorize / reconnect companion**. The code expires after five minutes; the saved phone token and pinned certificate authenticate subsequent connections. If authorizing a replacement phone, select **Forget authorised phone** on the TV. Authorization must use the exact TV identity, not an unknown network certificate. LAN port 6470 must be reachable; never forward it on the router.

Leave companion setup with Home on the TV. In the phone's Agent section try `Read the current screen`, `Select Search`, `Go home`, `Scroll down three times`, `Open YouTube`, or `Type hello`. **Stop** interrupts a task; using a manual remote button also cancels it. Connection/action errors and uncertain outcomes are displayed. Only one task runs, with a 60-second/35-action limit. Screens are processed locally; no LLM or external upload is used.

Limitations: this is a deterministic agent foundation, not a general language planner. Accessibility support depends on TV firmware and each app; custom video UIs may expose little information. Protected screenshots are never bypassed. OCR supports Latin text initially and supplies text/bounds, not proof of focus or clickability. Editable contents are redacted; typing is verified by the resulting field length where available, and reported unknown otherwise. Volume/media commands may also have unknown results. Sensitive tasks require manual control; the typed interpreter rejects them. Navigation stops on missing/ambiguous targets, stale screens, cycles or disconnection. Physical TV companion behavior has not been tested here. Stage 2 can call `AgentController.execute(text)` for voice input.

Dependencies: Java-WebSocket 1.5.7 is MIT licensed (`LICENSE-Java-WebSocket`); bundled ML Kit Text Recognition is used under Google's [ML Kit terms](https://developers.google.com/ml-kit/terms). No Firebase project or backend is required. Companion certificate generation is adapted from the MIT licensed AltRemote code already attributed above.

If Android refuses an APK update because its debug signing certificate differs from your previous Actions build, uninstall that app before installing this APK. Uninstalling the phone app removes its saved remote and companion credentials, so pair again.

## Agent Stage 2 voice

The phone Agent panel has a microphone button. Grant microphone permission, tap Speak, speak, then tap Finish speech if needed. Android recognition shows partial text; its final text enters the same instruction path as the editable text field. Choose Automatic, English (India), Hindi (India), or Marathi (India) in Voice and Groq settings. Available languages and partial results depend on the installed Android recognition service. Native recognition is the default.

For optional Groq, enter your API key on the phone in Voice and Groq settings and save it. Enable Groq for unclear instructions; clear local commands do not call it. Select Groq recognition mode only when you want to upload a short microphone recording for Whisper transcription. Tap Speak then Finish speech. Groq receives audio only in that selected mode. Recordings are temporary and deleted after transcription or cancellation. The key is encrypted with Android Keystore and stays on the phone. Groq intent model defaults to `openai/gpt-oss-20b`. This stage handles simple and observable commands; content playback requests that need deeper navigation report that Stage 3 is required. Physical voice and TV execution remain unverified until you test them.
