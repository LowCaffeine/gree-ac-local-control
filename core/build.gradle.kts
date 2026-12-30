plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// Shared by the phone app and the watch app:
//  - dev.accontrol.gree: the Gree local UDP protocol (used by the phone only)
//  - dev.accontrol.link: the phone <-> watch message format
android {
    namespace = "dev.accontrol.core"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = false }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
