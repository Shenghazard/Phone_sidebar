plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.cockpit.phone"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.cockpit.phone"
        minSdk = 31
        targetSdk = 36
        versionCode = 11
        versionName = "0.11"
    }

    signingConfigs {
        // Fixed key kept in the repo so every build can install over the last one (sideload only, not for Play).
        create("cockpit") {
            storeFile = file("cockpit.keystore")
            storePassword = "android"
            keyAlias = "cockpit"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("cockpit")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // Lets Float/Split ask Android for a freeform window (setLaunchWindowingMode is hidden from apps). ~10 KB.
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
}
