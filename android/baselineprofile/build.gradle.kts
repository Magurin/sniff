// Generates the app's baseline profile and startup profile (dex layout) on a connected device:
//   ./gradlew :app:generateReleaseBaselineProfile
// Output: app/src/release/generated/baselineProfiles/{baseline-prof.txt,startup-prof.txt}.
// Needs Android 13+ (no root) or a rooted device; see BaselineProfileGenerator.
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "app.sniff.baselineprofile"
    compileSdk = 37

    defaultConfig {
        minSdk = 28
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    targetProjectPath = ":app"
}

baselineProfile {
    // The connected emulator or phone (adb), not a Gradle managed device.
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.junit)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}
