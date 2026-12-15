plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.pruthvi.skydivetv.companion"
    compileSdk = 35
    defaultConfig { applicationId = "com.pruthvi.skydivetv.companion"; minSdk = 26; targetSdk = 35; versionCode = 3; versionName = "0.4" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    signingConfigs { getByName("debug") {
        enableV1Signing = true; enableV2Signing = true
        val store = System.getenv("SKYDIVE_SIGNING_STORE")?.let { file(it) }
        val password = System.getenv("SKYDIVE_SIGNING_PASSWORD")
        if (store?.isFile == true && !password.isNullOrBlank()) {
            storeFile = store
            storePassword = password
            keyAlias = "skydivetv"
            keyPassword = password
        }
    } }
    splits { abi { isEnable = false }; density { isEnable = false } }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { implementation("org.java-websocket:Java-WebSocket:1.5.7") }
