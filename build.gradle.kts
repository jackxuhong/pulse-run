// Plugins go on the build classpath here, so the Kotlin and Android plugins share one class loader. The Android
// plugin is only needed (and only fetched) when the app module is part of the build; see settings.gradle.kts.
buildscript {
    val hasSdk = System.getenv("ANDROID_HOME") != null || System.getenv("ANDROID_SDK_ROOT") != null ||
        rootDir.resolve("local.properties").let { it.exists() && it.readText().contains("sdk.dir") }
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.0.21")
        if (hasSdk) classpath("com.android.tools.build:gradle:8.5.2")
    }
}
