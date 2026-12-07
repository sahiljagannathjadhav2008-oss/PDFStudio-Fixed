plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing: CI supplies a keystore through environment variables (see .github/workflows/build.yml).
// Without them (e.g. a local build) the release APK falls back to the debug key so it stays installable.
val releaseKeystore: String? = System.getenv("PDFSTUDIO_KEYSTORE_PATH")

android {
    namespace = "com.sahiljadhav.pdfstudio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sahiljadhav.pdfstudio"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0-rc1"
        // Tesseract ships native libraries for four ABIs; keep the three that matter on real phones plus emulators.
        ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("PDFSTUDIO_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PDFSTUDIO_KEY_ALIAS")
                keyPassword = System.getenv("PDFSTUDIO_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8 stays off in Round 1: PDFBox uses reflection/resources and has not been shrink-tested yet.
            isMinifyEnabled = false
            signingConfig = if (releaseKeystore != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES")
    }
}

dependencies {
    implementation(project(":engine"))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
}
