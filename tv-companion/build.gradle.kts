plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "com.pruthvi.skydivetv.companion"
    compileSdk = 35
    defaultConfig { applicationId = "com.pruthvi.skydivetv.companion"; minSdk = 30; targetSdk = 35; versionCode = 1; versionName = "0.2" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { implementation("org.java-websocket:Java-WebSocket:1.5.7") }
