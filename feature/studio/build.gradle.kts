plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.crate.feature.studio"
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
    implementation(project(":core:ui"))
    implementation(project(":core:storage"))
    implementation(project(":core:bugreport"))
    implementation(project(":feature:records"))  // finding the beat of a file
    implementation(project(":feature:recorder")) // the screens' parts
    implementation(project(":feature:sampler"))  // kits, and reading MP3s and other files
    implementation(project(":feature:editor"))   // edits, the beat grid finder, reading WAVs
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.jump3r) // MP3s for Mixcloud
    testImplementation(libs.junit)
    testImplementation(libs.json) // the real org.json, since Android's is only a stub in unit tests
}
