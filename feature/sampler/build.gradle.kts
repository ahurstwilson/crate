plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.crate.feature.sampler"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core:ui"))
    implementation(project(":core:audio"))
    implementation(project(":core:storage"))
    implementation(project(":core:bugreport"))
    implementation(project(":core:push"))
    implementation(project(":feature:records"))  // finding the beat
    implementation(project(":feature:recorder")) // kits from your recordings
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation(libs.json) // the real org.json, since Android's is only a stub in unit tests
}
