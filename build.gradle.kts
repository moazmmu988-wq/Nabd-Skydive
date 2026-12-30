plugins {
    id("com.android.application") version "8.10.1"
    id("org.jetbrains.kotlin.android") version "2.1.20"
}

android {
    namespace = "dev.freedive"
    compileSdk = 36

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    flavorDimensions += "interaction"
    productFlavors {
        create("typed") { dimension = "interaction" }
        create("assistant") {
            dimension = "interaction"
            minSdk = 31
            applicationIdSuffix = ".assistant"
        }
        create("control") {
            dimension = "interaction"
            minSdk = 31
            applicationIdSuffix = ".control"
        }
    }

    sourceSets {
        getByName("control") {
            java.srcDir("src/assistant/kotlin")
            res.srcDir("src/assistant/res")
        }
        getByName("testControl").java.srcDir("src/testAssistant/kotlin")
        getByName("androidTestTyped").assets.srcDir("src/test/resources")
    }

    buildFeatures { buildConfig = true }

    // Ship both interface languages together.
    bundle {
        language { enableSplit = false }
    }

    signingConfigs {
        // One fixed key, committed, the same one نَبْض uses, so every build installs over the last.
        create("nabd") {
            storeFile = file("keys/nabd.jks")
            storePassword = "nabd2026"
            keyAlias = "nabd"
            keyPassword = "nabd2026"
        }
    }

    defaultConfig {
        applicationId = "dev.freedive"
        // The key is injected at build time from the CI secret, exactly as نَبْض does it, and
        // compiles to an empty string when the property is absent, so a local build has no key.
        val geminiKey = (project.findProperty("nabd.geminiKey") as String?) ?: ""
        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiKey\"")
        // His phone is arm64; the other three ABIs were 78 MB of the 103 MB APK.
        ndk { abiFilters += listOf("arm64-v8a") }
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = providers.gradleProperty("freediveVersionCode").get().toInt()
        versionName = providers.gradleProperty("freediveVersionName").get()
    }

    buildTypes {
        release {
            // Keep source archives and Git checkouts reproducible.
            vcsInfo.include = false
            signingConfig = signingConfigs.getByName("nabd")
        }
        debug {
            versionNameSuffix = "-dev"
            enableUnitTestCoverage = true
            // The emulator that proves a build runs is x86_64; the shipped APK stays arm64 only.
            ndk { abiFilters += "x86_64" }
        }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    "controlImplementation"("com.google.mlkit:genai-prompt:1.0.0")
    "controlImplementation"("com.google.mlkit:text-recognition:16.0.1")
    "controlImplementation"("com.squareup.okhttp3:okhttp:5.3.2")
    "controlImplementation"("io.github.webrtc-sdk:android:150.7871.10")
    testImplementation("junit:junit:4.13.2")
    "testControlImplementation"("org.robolectric:robolectric:4.18.1")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.4.1")
}
