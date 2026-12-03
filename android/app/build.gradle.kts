plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ---- Rust core -------------------------------------------------------------
// The app's logic lives in ../../core (Rust). Every build compiles it for the
// phone with cargo-ndk and regenerates the Kotlin bindings with UniFFI.
val coreDir = rootDir.resolve("../core")
val rustJniDir = layout.buildDirectory.dir("rustJniLibs")
val bindingsDir = layout.buildDirectory.dir("generated/uniffi")

val cargoBuild by tasks.registering(Exec::class) {
    group = "rust"
    description = "Build the Rust core for Android (arm64)"
    workingDir(coreDir)
    commandLine(
        "cargo", "ndk",
        "-t", "arm64-v8a",
        "--platform", "31",
        "-o", rustJniDir.get().asFile.absolutePath,
        "build", "--release",
    )
}

val uniffiBindings by tasks.registering(Exec::class) {
    group = "rust"
    description = "Generate Kotlin bindings for the Rust core"
    dependsOn(cargoBuild)
    workingDir(coreDir)
    commandLine(
        "cargo", "run", "--bin", "uniffi-bindgen", "--",
        "generate",
        "--library", "target/aarch64-linux-android/release/libwallet_core.so",
        "--language", "kotlin",
        "--config", "uniffi.toml",
        "--out-dir", bindingsDir.get().asFile.absolutePath,
    )
}

tasks.named("preBuild") { dependsOn(uniffiBindings) }

// ---- Android ---------------------------------------------------------------
android {
    namespace = "nl.steefyo.mywallet"
    compileSdk = 35

    defaultConfig {
        applicationId = "nl.steefyo.mywallet"
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        // A fixed key in the repo so every CI build can update the installed app.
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
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDir(rustJniDir)
            java.srcDir(bindingsDir)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Home-screen widgets
    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Camera for live scanning (decoding itself happens in Rust)
    val camerax = "1.4.1"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    // UniFFI's Kotlin bindings call into Rust through JNA
    implementation("net.java.dev.jna:jna:5.15.0@aar")
}
