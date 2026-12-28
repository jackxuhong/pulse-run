plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.pulse.run"
    compileSdk = 34

    defaultConfig {
        applicationId = "app.pulse.run"
        minSdk = 24          // Android 7.0, the treadmill console
        targetSdk = 28       // keeps the console's older Bluetooth and storage rules
        versionCode = 5
        versionName = "1.2.0"
    }

    // The one key every real build is signed with, so updates install over each other. See README, "Signing".
    val keystore = System.getenv("PULSE_KEYSTORE").orEmpty()
    signingConfigs {
        if (keystore.isNotEmpty()) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("PULSE_KEYSTORE_PASSWORD")
            keyAlias = "pulse-run"
            keyPassword = storePassword
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Without the key (a fork, or a quick local build) it falls back to this machine's debug key.
            signingConfig = signingConfigs.getByName(if (keystore.isNotEmpty()) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions { jvmTarget = "1.8" }

    lint {
        // targetSdk 28 is on purpose: the console runs Android 7 and the app is installed by hand, not from a store.
        disable += setOf("ExpiredTargetSdkVersion", "OldTargetApi")
        abortOnError = false
    }
}

dependencies {
    implementation(project(":core"))
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")
}
