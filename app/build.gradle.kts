plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.infdev.storageclient"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.infdev.storageclient"
        minSdk = 26 // required for BiometricPrompt + EncryptedSharedPreferences
        targetSdk = 34
        versionCode = 7
        versionName = "4.0.0-pre1"

        // The Rust engine (engine/) is built for 64-bit ARM only: every current phone.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // One permanent signing key, so a new APK installs over the old one.
    // CI passes it in through environment variables; without them the local debug key is used.
    val keystorePath = System.getenv("KEYSTORE_FILE")
    signingConfigs {
        if (!keystorePath.isNullOrBlank()) {
            create("stable") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }
    lint { checkReleaseBuilds = false }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("stable") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.fragment:fragment-ktx:1.8.2")

    // Compose
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Biometric auth
    // QR scanner supplied by Google Play services: no camera permission, tiny APK cost.
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("androidx.biometric:biometric:1.1.0")

    // Encrypted local storage for the paired api_key / login_code
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // Networking
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Image loading for Gallery thumbnails
    implementation("io.coil-kt:coil-compose:2.6.0")

    // Background auto-backup for Gallery
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    // Navigation between tabs
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // Rust engine bindings (UniFFI Kotlin) load the native library through JNA.
    implementation("net.java.dev.jna:jna:5.14.0@aar")
}
