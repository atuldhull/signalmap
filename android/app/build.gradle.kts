plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "org.signalmap"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.signalmap"
        minSdk = 31          // TelephonyCallback (C) needs API 31
        targetSdk = 36       // keep ≤ 36: Android 17 adds ACCESS_LOCAL_NETWORK for LAN upload
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(17) }
    buildFeatures { compose = true }
    // contracts/ is the single source of truth for thresholds (profiles_v1.json)
    sourceSets["main"].assets.srcDirs("../../contracts")
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.07.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")   // outdoor GPS (Fused)
    implementation("org.maplibre.gl:android-sdk-opengl:12.3.1")   // outdoor map; OpenGL build works on budget phones
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")   // real org.json for JVM unit tests
}
