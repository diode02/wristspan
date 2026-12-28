plugins {
    id("com.android.application")
}

android {
    namespace = "dev.watchvoice"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.watchvoice"
        minSdk = 33
        targetSdk = 35
        versionCode = 25
        versionName = "0.25"
    }

    // AIDL interface for the Shizuku user service that stops COROS during voice takeover.
    buildFeatures {
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Keep debug test installs separate from the existing Watch Voice package when requested.
    val sideBySide = providers.gradleProperty("wristspanSideBySide").orNull == "true"
    if (sideBySide) {
        buildTypes.getByName("debug") {
            applicationIdSuffix = ".wristspan"
        }
    }

    // A public build can coexist with both legacy and developer installs.
    buildTypes.getByName("release") {
        applicationIdSuffix = ".wristspan.release"
    }

    val localKeystore = providers.environmentVariable("WATCH_VOICE_KEYSTORE").orNull
    if (localKeystore != null) {
        val existing = file(localKeystore)
        require(existing.isFile) { "WATCH_VOICE_KEYSTORE must point to an existing keystore" }
        signingConfigs.getByName("debug") {
            storeFile = existing
            storePassword = providers.environmentVariable("WATCH_VOICE_STORE_PASSWORD").orNull ?: "android"
            keyAlias = providers.environmentVariable("WATCH_VOICE_KEY_ALIAS").orNull ?: "androiddebugkey"
            keyPassword = providers.environmentVariable("WATCH_VOICE_KEY_PASSWORD").orNull ?: "android"
        }
    }

    lint {
        abortOnError = true
    }
}

dependencies {
    // Shizuku runs one shell-level command (stop COROS) when voice takeover is enabled.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    // org.json based on Android's version, for JVM tests. It keeps key order, so tests build the same request
    // text as the phone.
    testImplementation("com.tdunning:json:1.8")
}
