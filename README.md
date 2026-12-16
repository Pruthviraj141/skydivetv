# SkyDiveTV

A personal Android phone remote and screen-aware agent for Google TV. The native Remote v2 controls, discovery and initial pairing have been tested by the owner. Agent workflows still require testing on the Thomson TV.

## Install and update

1. Open the latest successful [Build APK run](https://github.com/Pruthviraj141/skydivetv/actions/workflows/build-apk.yml). Download **SkyDiveTV-debug** and **SkyDiveTV-Companion-debug**. Unzip each artifact; install `app-debug.apk` on the phone and sideload `tv-companion-debug.apk` on the TV.
2. Keep both devices on the same Wi-Fi. Open the phone app; select the TV if prompted. Enter the *native TV remote* pairing code once. This code may contain digits and letters A–F.
3. Open SkyDiveTV Companion on the TV. Select **Enable accessibility**, turn on **SkyDiveTV Companion** in Android settings, and return to the companion screen. If Android shows restricted-settings instructions, follow its supported settings flow.
4. The phone discovers the companion automatically. On first connection, select **Allow this phone** on the TV using the D-pad. No companion numeric code is needed. The TV approval saves a phone token for later automatic reconnection.
5. On the phone, use the remote controls or tap **Speak** and say a command. The final Android speech transcript submits automatically. Typed commands use **Execute**; **Stop** cancels the agent. Simple Home, Back, volume and media commands need only the native remote connection.

Both APKs use the persistent private CI signing key. In-place updates should retain saved pairing, encrypted Groq keys and companion authorization. If Android reports `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, uninstall *only the affected app*, then install its new APK. Uninstalling the phone app erases its saved pairing and settings; uninstalling the TV companion requires enabling accessibility and approving the phone again.

## Limits and recovery

The TV companion requires manual accessibility approval and can observe only what Android or the current TV app exposes. Screenshot capture requires Android 11/API 30 and cannot bypass protected windows. Agent navigation stops when focus, text or playback cannot be verified; it does not claim success from a sent command alone. The ordinary remote continues to work when the companion or Groq is unavailable. The Settings section shows connection diagnostics and a manual IP fallback. Use **Reconnect TV** for a temporary network failure; use **Pair again** only if the TV certificate changed.

The companion is a standalone APK with minSdk 26 and no native libraries; GitHub Actions validates its manifest, ZIP, alignment and signature. If installation fails, run `adb install -r tv-companion-debug.apk` and note the exact `INSTALL_FAILED_*` error. ADB is optional for installation and not used by the ordinary remote.

## Development

Builds run in [GitHub Actions](https://github.com/Pruthviraj141/skydivetv/actions/workflows/build-apk.yml), producing `SkyDiveTV-debug` and `SkyDiveTV-Companion-debug`. No local Android SDK is required. The optional `.venv/bin/python tools/tv_test.py` tests Remote v2 discovery, pairing and basic commands independently; keep its credentials out of Git.

Remote protocol code is adapted from MIT-licensed [AltRemote](https://github.com/soupfly/AltRemote); see `LICENSE-AltRemote`. TV transport uses MIT-licensed Java-WebSocket; see `LICENSE-Java-WebSocket`. Bundled ML Kit OCR runs on the phone under [ML Kit terms](https://developers.google.com/ml-kit/terms). No external backend is required. Groq is optional and configured on the phone only.
