plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.protobuf")
}
android {
    namespace = "com.pruthvi.skydivetv"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.pruthvi.skydivetv"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "0.7"
    }
    buildFeatures { compose = true; buildConfig = true }
    signingConfigs {
        getByName("debug") {
            val store = System.getenv("SKYDIVE_SIGNING_STORE")?.let { file(it) }
            val password = System.getenv("SKYDIVE_SIGNING_PASSWORD")
            if (store?.isFile == true && !password.isNullOrBlank()) {
                storeFile = store
                storePassword = password
                keyAlias = "skydivetv"
                keyPassword = password
            }
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
protobuf {
    protoc { artifact = "com.google.protobuf:protoc:4.30.2" }
    generateProtoTasks { all().forEach { it.builtins { create("java") { option("lite") } } } }
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    implementation("org.java-websocket:Java-WebSocket:1.5.7")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("com.google.protobuf:protobuf-javalite:4.30.2")
}
