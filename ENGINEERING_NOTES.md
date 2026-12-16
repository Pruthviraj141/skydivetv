# SkyDiveTV V2 engineering notes

- Remote v2 uses the paired client certificate on TLS port 6466. The TV drives Configure, SetActive and Start; ping requests require prompt replies. Current Kotlin implementation already handles framing and keys. Reference: `tronikos/androidtvremote2` and the MIT licensed `AltRemote` code already attributed in this repository.
- A socket EOF or TLS close after pairing does not prove that credentials were revoked. Preserve the Keystore identity and retry temporary failures; compare the server certificate fingerprint before declaring the TV ready.
- Android accessibility has separate input and accessibility focus. Node actions must be resolved against the current screen revision. Screenshots require API 30 and may be blocked by protected content.
- TV Compose and Android views require visible focus and D-pad reachable buttons. Accessibility approval remains a manual Android Settings step.
- SpeechRecognizer supplies partial and final results through callbacks; sessions are bounded and run on the main thread. ML Kit OCR runs on the phone only.
- UI transition graphs can reduce repeated navigation, but observed focus transitions must supersede geometric guesses. Agent completion requires evidence of the requested outcome, not merely a sent key or launched app.
- Groq is optional. Validate model decisions against the current screen and action allowlist. Never put credentials or private screen content in source or logs.

Implementation priorities: pairing persistence and retry classification; TV approval and D-pad setup; focus observation; goal tracking and YouTube flow; voice lifecycle; UI clarity; CI APK validation.
