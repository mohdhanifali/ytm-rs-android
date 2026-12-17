plugins {
    id("com.android.application") version "8.9.2"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}
android {
    namespace = "io.github.mohdhanifali.ytmrs"
    compileSdk = 35
    defaultConfig {
        applicationId = "io.github.mohdhanifali.ytmrs"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "0.6.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("com.squareup.okhttp3:okhttp:5.1.0")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
}
