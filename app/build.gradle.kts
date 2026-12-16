
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.discold.presence"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.discold.presence"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "0.3.1"
    }

    // One fixed signing key for every build, so a new APK installs over the old one
    // instead of failing with "package conflicts with an existing package".
    signingConfigs {
        getByName("debug") {
            storeFile = file("discold-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
