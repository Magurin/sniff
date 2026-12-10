import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.androidx.baselineprofile)
}

// Backend URLs. Override with -Psniff.releaseApiBaseUrl=... / -Psniff.debugApiBaseUrl=... or in
// gradle.properties. Debug talks to the deployed Worker by default; for a local `wrangler dev`, pass
// -Psniff.debugApiBaseUrl=http://127.0.0.1:8787 and run `adb reverse tcp:8787 tcp:8787`. (Android 17
// blocks apps from 10.0.2.2 without the local-network permission; adb reverse avoids it.)
val releaseApiBaseUrl: String =
    providers.gradleProperty("sniff.releaseApiBaseUrl").getOrElse("https://sniff-worker.sniff-worker.workers.dev")
val debugApiBaseUrl: String =
    providers.gradleProperty("sniff.debugApiBaseUrl").getOrElse(releaseApiBaseUrl)

// Release signing: android/keystore.properties (git-ignored) with storeFile, storePassword,
// keyAlias, keyPassword. Without it the release build is unsigned.
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "app.sniff"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.sniff"
        minSdk = 26
        targetSdk = 37
        versionCode = 5
        versionName = "0.4.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Cleartext to 127.0.0.1 is allowed only in debug (src/debug/res/xml/network_security_config.xml).
            buildConfigField("String", "API_BASE_URL", "\"$debugApiBaseUrl\"")
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
        release {
            buildConfigField("String", "API_BASE_URL", "\"$releaseApiBaseUrl\"")
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfigs.findByName("release")?.let { signingConfig = it }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // arm64 for Seeker and phones; x86_64 so the same APK installs on an emulator.
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The UI is English only: keep libraries' translations out of the APK and the store listing.
    androidResources {
        localeFilters += listOf("en")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.all {
            // Lets JVM tests read contracts/fixtures without copying them.
            it.systemProperty("sniff.contractsDir", rootProject.file("../contracts").absolutePath)
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    // Installs the baseline profile (src/release/generated/baselineProfiles) on sideloaded
    // installs too; the Play Store and dApp Store installs get it from the APK at install time.
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    implementation(libs.androidx.navigation.compose)

    // Wallet: Seeker Connect (MWA under the hood).
    implementation(libs.multimult)
    implementation(libs.seeker.connect)
    implementation(libs.seeker.connect.compose)

    // Network and data.
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // Home-screen widget (reads the local watchlist and history only).
    implementation(libs.androidx.glance.appwidget)

    // Capture: on-device OCR and QR (bundled models, no Play Services download).
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
