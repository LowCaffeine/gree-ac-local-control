import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing. Nothing secret is stored in the repo:
//  - CI: SIGNING_STORE_FILE, SIGNING_STORE_PASSWORD, SIGNING_KEY_ALIAS, SIGNING_KEY_PASSWORD
//    environment variables (filled from GitHub Secrets by .github/workflows/release.yml).
//  - Local: keystore/keystore.properties (git-ignored) with storeFile, storePassword,
//    keyAlias, keyPassword. storeFile is relative to the keystore/ folder.
// With neither, the release APK is built unsigned.
val keystoreProps = Properties().apply {
    val env = System.getenv()
    if (!env["SIGNING_STORE_FILE"].isNullOrBlank()) {
        setProperty("storeFile", env.getValue("SIGNING_STORE_FILE"))
        setProperty("storePassword", env["SIGNING_STORE_PASSWORD"].orEmpty())
        setProperty("keyAlias", env["SIGNING_KEY_ALIAS"].orEmpty())
        setProperty("keyPassword", env["SIGNING_KEY_PASSWORD"].orEmpty())
    } else {
        val f = rootProject.file("keystore/keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
}
fun keystoreFile(path: String): File =
    File(path).takeIf { it.isAbsolute } ?: rootProject.file("keystore/$path")

android {
    namespace = "dev.accontrol"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.accontrol"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "2.7"
    }

    signingConfigs {
        create("release") {
            if (keystoreProps.isNotEmpty()) {
                storeFile = keystoreFile(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystoreProps.isNotEmpty()) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures {
        compose = true
        buildConfig = false
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.version",
                "/META-INF/*.kotlin_module",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
                "/kotlin/**",
            )
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(project(":core"))
    // Phone <-> watch link (Wearable Data Layer)
    implementation("com.google.android.gms:play-services-wearable:19.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
