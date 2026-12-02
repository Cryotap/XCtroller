plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.xctroller.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.xctroller.app"
        minSdk = 29
        targetSdk = 36
        // Bump appVersionCode and versionName with every update so Android installs over the old app.
        // CI run numbers are mixed in, so a rebuild is never older than the last install.
        val appVersionCode = 3
        val ciRun = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
        versionCode = maxOf(appVersionCode, ciRun + 100)
        versionName = "0.3"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        create("ci") {
            val ks = System.getenv("KEYSTORE_FILE")
            if (ks != null && file(ks).exists()) {
                storeFile = file(ks)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("ci")
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    // The Rust library is compiled by cargo-ndk into src/main/jniLibs.
    sourceSets["main"].jniLibs.srcDir("src/main/jniLibs")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

// No third-party libraries: everything uses the Android framework, so the APK stays tiny.
