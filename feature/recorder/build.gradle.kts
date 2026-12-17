plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.crate.feature.recorder"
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
    implementation(project(":core:audio"))
    implementation(project(":core:storage"))
    implementation(project(":core:bugreport"))
    implementation(project(":feature:records")) // "now playing" picks from your Records list
    implementation(libs.onnxruntime) // the stems trial's network (Demucs), on the phone's processor
    implementation(libs.jump3r) // MP3s (Save as tracks; Studio uses it too, for Mixcloud)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
    testImplementation(libs.junit)
    testImplementation(libs.json) // the real org.json, since Android's is only a stub in unit tests
}
