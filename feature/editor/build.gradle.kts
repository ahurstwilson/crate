plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.crate.feature.editor"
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
    implementation(project(":feature:records"))  // finding the beat
    implementation(project(":feature:recorder")) // edits of your recordings, and the screens' parts
    implementation(project(":feature:sampler"))  // reading MP3s and other files
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
    testImplementation(libs.junit)
    testImplementation(libs.json) // the real org.json, since Android's is only a stub in unit tests
}
