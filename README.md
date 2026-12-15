# SkyDiveTV

Personal Google TV remote, Part 1. On launch it discovers Android TV Remote v2 devices over mDNS, pairs with the TV's displayed code, and reconnects with an Android Keystore identity. Manual IP entry is a fallback. TV operation is unverified until tested on the Thomson TV.

## Install

Download `SkyDiveTV-debug` from the latest [Build APK action](https://github.com/Pruthviraj141/skydivetv/actions/workflows/build-apk.yml), unzip it, and install `app-debug.apk` on the phone. Connect phone and TV to the same Wi-Fi. Open the app, select a TV if more than one appears, and enter the code shown on the TV. Use the controls after status says Connected. Text needs a TV text field focused.

## Python check

With the existing `.venv`, run `.venv/bin/python tools/tv_test.py` to discover, pair, and send Home and Right. Use `--host IP` if discovery fails. Test credentials stay in `~/.skydivetv` and must never be committed.

Protocol Kotlin and protobuf files adapted from [AltRemote](https://github.com/soupfly/AltRemote), MIT licensed; see `LICENSE-AltRemote`. Python test uses [androidtvremote2](https://github.com/tronikos/androidtvremote2), Apache 2.0.

## Agent Stage 1 — phone + TV companion

Download both `SkyDiveTV-debug` and `SkyDiveTV-Companion-debug` from the same successful GitHub Actions run. Unzip the artifacts. Update the phone app with `app-debug.apk` and sideload `tv-companion-debug.apk` on the Google TV using your preferred APK transfer/file manager app. Alternatively enable developer options and network debugging for installation with `adb install -r tv-companion-debug.apk`; ADB is an optional installation method, not required for ordinary remote use.

On TV open **SkyDiveTV Companion**, choose **Accessibility settings**, and manually enable **SkyDiveTV Companion**. Return to its setup screen. The phone now discovers the companion on the same selected TV automatically. On first use, compare the 12-character certificate ending shown on both devices, check **Fingerprint matches TV**, then enter the six-digit TV code in the phone's Agent section and tap **Connect agent**. Tap **Start / new authorization code** on the TV if the code expired. The phone saves its companion identity for automatic reconnection; the ordinary TV remote remains usable if accessibility is disabled. If the TV says authorization was rejected after reinstalling the phone app, tap **Forget authorised phone** then **Start / new authorization code** on the TV and approve again. Keep both devices on the same Wi-Fi and do not forward port 6470.

Leave companion setup with Home on the TV. In the phone's Agent section try `Read the current screen`, `Select Search`, `Go home`, `Scroll down three times`, `Open YouTube`, or `Type hello`. **Stop** interrupts a task; using a manual remote button also cancels it. Connection/action errors and uncertain outcomes are displayed. Only one task runs, with a 60-second/35-action limit. Screens are processed locally; no LLM or external upload is used.

Limitations: this is a deterministic agent foundation, not a general language planner. Accessibility support depends on TV firmware and each app; custom video UIs may expose little information. Protected screenshots are never bypassed. OCR supports Latin text initially and supplies text/bounds, not proof of focus or clickability. Editable contents are redacted; typing is verified by the resulting field length where available, and reported unknown otherwise. Volume/media commands may also have unknown results. Sensitive tasks require manual control; the typed interpreter rejects them. Navigation stops on missing/ambiguous targets, stale screens, cycles or disconnection. Physical TV companion behavior has not been tested here. Stage 2 can call `AgentController.execute(text)` for voice input.

Dependencies: Java-WebSocket 1.5.7 is MIT licensed (`LICENSE-Java-WebSocket`); bundled ML Kit Text Recognition is used under Google's [ML Kit terms](https://developers.google.com/ml-kit/terms). No Firebase project or backend is required. Companion certificate generation is adapted from the MIT licensed AltRemote code already attributed above.

If Android refuses an APK update because its debug signing certificate differs from your previous Actions build, uninstall that app before installing this APK. Uninstalling the phone app removes its saved remote and companion credentials, so pair again.

## Agent Stage 2 voice

The phone Agent panel has a microphone button. Grant microphone permission, tap Speak, speak, then tap Finish speech if needed. Android recognition shows partial text; its final text enters the same instruction path as the editable text field. Choose Automatic, English (India), Hindi (India), or Marathi (India) in Voice and Groq settings. Available languages and partial results depend on the installed Android recognition service. Native recognition is the default.

For optional Groq, enter your API key on the phone in Voice and Groq settings and save it. Enable Groq for unclear instructions; clear local commands do not call it. Select Groq recognition mode only when you want to upload a short microphone recording for Whisper transcription. Tap Speak then Finish speech. Groq receives audio only in that selected mode. Recordings are temporary and deleted after transcription or cancellation. The key is encrypted with Android Keystore and stays on the phone. Groq intent model defaults to `openai/gpt-oss-20b`. This stage handles simple and observable commands; content playback requests that need deeper navigation report that Stage 3 is required. Physical voice and TV execution remain unverified until you test them.

## Final V1 agent

Update both APKs from the same successful Actions run. Existing application IDs are preserved. This release introduces a private persistent signing key held only in GitHub Actions secrets. Existing APKs signed by the old runner-specific debug key may need a one-time uninstall before installation; future APKs from this workflow use the same key. Uninstalling the phone app deletes saved pairing and keys. No private signing key is committed.

In Voice and Groq settings select a key slot, paste a key and Save. You can also paste multiple `NAME=value` lines in order: primary, backup 1, backup 2, optional backup 3. Four encrypted slots accept the credentials you own; choose a primary explicitly. Enable authorised backups only if wanted. Authentication failures disable that credential until it is saved again. Rate limits impose one shared cooldown and never trigger key rotation. Validate credentials/models checks the models endpoint without exposing keys. The phone has one persistent OkHttp client (Apache 2.0, LICENSE-OkHttp) with cancellation-aware calls.

Enable Groq reasoning for unfamiliar screens. Cloud screenshot analysis is a separate opt-in setting: eligible images go to Groq's configured vision model only after local observation/OCR proves insufficient. Password/editable and known sensitive screens are blocked; keep cloud screenshots off for private apps. No permanent image/audio history is kept. Local controls remain available without Groq.

Search/content tasks now observe milestones: app active, search field, entered query, submitted results, content selection, playback evidence. They stop on uncertainty rather than repeating text or unknown transitions. Content ordinals require an exposed accessibility collection. Apps with incomplete trees or unusual keyboards may require manual input. Playback is only verified when accessible player evidence exists; otherwise selection is explicitly uncertain. Model decisions cannot confirm completion by themselves. TV focus behavior, OCR, voice languages, search submission and playback still require real-device testing.

## Companion APK compatibility

The companion supports Android 8.0 / API 26 and newer. Accessibility screenshots require Android 11 / API 30; older TVs return an explicit unsupported result while accessibility trees and actions remain available. The standalone companion contains no native libraries, so it supports both 32-bit ARM and ARM64 without separate APKs. CI validates the actual APK's merged manifest, ZIP integrity, alignment and signatures before publishing it; validation evidence is a separate artifact. Companion-only changes do not rebuild the mobile application.

Download `SkyDiveTV-Companion-debug`, **unzip the downloaded artifact**, and transfer the enclosed `tv-companion-debug.apk` (not the artifact ZIP or the phone APK). Open that APK on the TV with permission to install from your file manager. If installation still fails, run `adb install -r tv-companion-debug.apk` and share the `INSTALL_FAILED_*` / `INSTALL_PARSE_FAILED_*` error; `adb shell getprop ro.build.version.sdk` reports the TV's API level. A TV model year does not establish its Android version. If an old debug build has a different signing certificate, uninstall only SkyDiveTV Companion and reinstall, then re-enable accessibility and authorise the phone again. This release changes the mobile APK, so install both new APKs.

## Unified release update

Download both APK artifacts from the same successful build run and unzip each artifact before installation. This release switches from runner-specific debug signing to a private persistent key. Android may reject this one-time transition with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. If that happens, uninstall **only the affected app** and install its new APK. Future updates from this workflow should install in place. Reinstalling the phone app loses saved remote pairing and Groq keys; re-enter them on the phone. Reinstalling the TV companion requires enabling Accessibility and approving its code again. No keys or pairing credentials are included in the APKs.

## Release 0.5 checks

The mobile app now reacts to Wi-Fi network changes, keeps explicit remote voice commands independent of screen observation, shows companion approval and failure states, and can copy sanitized diagnostics from Settings. The TV companion keeps API 26 support and captures screenshots only on API 30+, compressing them away from the TV UI thread. Search/card navigation remains bounded and requires real screen evidence. Both APKs use the same private signing key as release 0.4, so in-place updates should preserve phone pairing and encrypted keys; Android may still require re-enabling the TV Accessibility service after an update.
