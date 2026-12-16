plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.shmsw"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.shmsw"
        minSdk = 26
        targetSdk = 35
        // Every CI build gets a higher number, so a new build can always update an older one.
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1)
        versionName = "0.1.0"
        // Public values only (the publishable key is designed to ship inside apps).
        buildConfigField("String", "SUPABASE_URL", "\"https://ccshmpaejvwpsthbvsww.supabase.co\"")
        buildConfigField("String", "SUPABASE_KEY", "\"sb_publishable_lv1axXN_n4UIWP4cxelwXA_NCo3tBbu\"")
    }
    // One fixed signing key for every build. Without it each CI run signs with a fresh random debug key,
    // and Android refuses to install a build over an older one ("App not installed").
    signingConfigs {
        create("shmsw") {
            storeFile = file("shmsw-release.jks")
            storePassword = "shmsw-binary-beast"
            keyAlias = "shmsw"
            keyPassword = "shmsw-binary-beast"
            // v1 as well as v2/v3: some vendor installers still verify the old jar signature.
            enableV1Signing = true; enableV2Signing = true; enableV3Signing = true
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildTypes {
        debug { signingConfig = signingConfigs.getByName("shmsw") }
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("shmsw") }
    }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.google.zxing:core:3.5.3")
    // On-device speech recognition (Vosk). Models are downloaded by the user, not bundled.
    implementation("net.java.dev.jna:jna:5.13.0@aar")
    implementation("com.alphacephei:vosk-android:0.3.47")
    val camerax = "1.4.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
