plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// GitHub ob vsaki gradnji da zaporedno stevilko. Aplikacija jo primerja z zadnjim Release.
val ciBuild = (System.getenv("GITHUB_RUN_NUMBER") ?: "0").toIntOrNull() ?: 0

android {
    namespace = "si.foqs.diktat"
    compileSdk = 35

    defaultConfig {
        applicationId = "si.foqs.diktat"
        minSdk = 29
        targetSdk = 34
        versionCode = 100 + ciBuild
        versionName = "0.14 (build $ciBuild)"
    }

    // Stalen podpis, da se nova verzija namesti cez staro in dovoljenja ostanejo.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
