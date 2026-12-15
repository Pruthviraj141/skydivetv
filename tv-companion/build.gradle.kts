plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.pruthvi.skydivetv.companion"
    compileSdk = 35
    defaultConfig { applicationId = "com.pruthvi.skydivetv.companion"; minSdk = 26; targetSdk = 35; versionCode = 2; versionName = "0.3" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    signingConfigs { getByName("debug") { enableV1Signing = true; enableV2Signing = true } }
    splits { abi { isEnable = false }; density { isEnable = false } }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { implementation("org.java-websocket:Java-WebSocket:1.5.7") }
