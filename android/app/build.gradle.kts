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
        ndk { abiFilters += "arm64-v8a" }   // the wake-word library ships for 64-bit ARM phones only (keeps the APK small)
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
        release { isMinifyEnabled = true; isShrinkResources = true; proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro"); signingConfig = signingConfigs.getByName("shmsw") }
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
    implementation("org.apache.commons:commons-compress:1.27.1")   // unpack the wake-word model (.tar.bz2) straight from its official GitHub release
    val camerax = "1.4.0"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
