plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.write.android"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.write"
        minSdk = 26          // Android 8; covers the MatePad Pro (HarmonyOS 2 runs Android 10 apps)
        targetSdk = 36
        versionCode = 24
        versionName = "1.6.7"
        // Phones and tablets with 64- or 32-bit ARM chips (all Honor/Huawei devices); keeps the OCR runtime small.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Release signing comes from the environment, never from the repository.
    val ks = System.getenv("WRITE_KEYSTORE")
    signingConfigs {
        if (ks != null) create("release") {
            storeFile = file(ks)
            storePassword = System.getenv("WRITE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("WRITE_KEY_ALIAS") ?: "write"
            keyPassword = System.getenv("WRITE_KEY_PASSWORD") ?: System.getenv("WRITE_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (ks != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // The screens are shared with the desktop app: one UI codebase compiled for both platforms.
    sourceSets["main"].kotlin.directories += "../ui/src/main/kotlin"
    // On-device OCR models, checked against pinned SHA-256 sums when loaded.
    sourceSets["main"].assets.directories += "../ocr"
    sourceSets["main"].assets.directories += "../brands"
    sourceSets["main"].assets.directories += "../fonts"

    packaging {
        resources.excludes += listOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/*.version", "META-INF/LICENSE*", "META-INF/NOTICE*", "**/*.kotlin_builtins")
    }

    // One APK for every phone, plus a smaller one for 64-bit phones only (every recent Honor and Huawei device).
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = true
        }
    }

    dependenciesInfo {
        // Don't embed Google's encrypted dependency report in the APK: nothing in Write is for Google to read.
        includeInApk = false
        includeInBundle = false
    }
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":core"))
    implementation(libs.zxing.core)
    implementation(libs.onnxruntime.android)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.coroutines.android)
}
