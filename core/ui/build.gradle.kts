plugins {
    alias(libs.plugins.android.library)
}

// The look of the whole app, in one place: colours, text sizes, spacing, buttons, cards,
// joined choices, knobs, and the colours the pads, piano and timelines draw with.
android {
    namespace = "app.crate.core.ui"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
}
