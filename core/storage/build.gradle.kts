plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.crate.core.storage"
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
    api(libs.androidx.documentfile)
    testImplementation(libs.junit)
    testImplementation(libs.json) // the real org.json, since Android's is only a stub in unit tests
}
