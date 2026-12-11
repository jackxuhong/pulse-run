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
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key unless you set up your own; see README.
            signingConfig = signingConfigs.getByName("debug")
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
