plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "id.bereshp"
    compileSdk = 35
    defaultConfig {
        applicationId = "id.bereshp"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }
    buildFeatures { buildConfig = true }
    buildTypes {
        debug { ndk { abiFilters += "x86_64" } }                       // untuk emulator
        release { isMinifyEnabled = false; ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false; abortOnError = false }
}
dependencies {
    implementation("com.google.mlkit:text-recognition:16.0.1") // baca teks di gambar, modelnya ikut di dalam APK
}
