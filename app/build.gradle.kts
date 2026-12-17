
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The Discord Social SDK is never committed. CI (or you) extracts the SDK .aar into app/sdk/;
// when it is there the native presence bridge is built, otherwise the app builds without it.
val sdkDir = file("sdk")
val hasSdk = file("sdk/prefab/modules/discord_partner_sdk/include/discordpp.h").exists() &&
    file("sdk/jni/arm64-v8a").isDirectory

android {
    namespace = "com.discold.presence"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.discold.presence"
        minSdk = 26
        targetSdk = 35
        versionCode = 14
        versionName = "0.5.0"
        if (hasSdk) {
            ndk { abiFilters += listOf("arm64-v8a") }
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DSDK_DIR=${sdkDir.absolutePath}", "-DANDROID_STL=c++_shared")
                }
            }
        }
    }
    if (hasSdk) {
        externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
        sourceSets.getByName("main").jniLibs.srcDir("sdk/jni")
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

    buildTypes {
        release {
            // Release build, signed with the same fixed key so it installs over earlier test builds.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = false
            isDebuggable = false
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

dependencies {
    if (hasSdk) implementation(fileTree("sdk/libs") { include("*.jar") })
}
