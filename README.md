# SkyDiveTV

Personal Google TV remote, Part 1. On launch it discovers Android TV Remote v2 devices over mDNS, pairs with the TV's displayed code, and reconnects with an Android Keystore identity. Manual IP entry is a fallback. TV operation is unverified until tested on the Thomson TV.

## Install

Download `SkyDiveTV-debug` from the latest [Build APK action](https://github.com/Pruthviraj141/skydivetv/actions/workflows/build-apk.yml), unzip it, and install `app-debug.apk` on the phone. Connect phone and TV to the same Wi-Fi. Open the app, select a TV if more than one appears, and enter the code shown on the TV. Use the controls after status says Connected. Text needs a TV text field focused.

## Python check

With the existing `.venv`, run `.venv/bin/python tools/tv_test.py` to discover, pair, and send Home and Right. Use `--host IP` if discovery fails. Test credentials stay in `~/.skydivetv` and must never be committed.

Protocol Kotlin and protobuf files adapted from [AltRemote](https://github.com/soupfly/AltRemote), MIT licensed; see `LICENSE-AltRemote`. Python test uses [androidtvremote2](https://github.com/tronikos/androidtvremote2), Apache 2.0.
