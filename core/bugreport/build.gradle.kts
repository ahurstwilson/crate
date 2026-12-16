plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.crate.core.bugreport"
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
    api(libs.androidx.activity.ktx)
    implementation(libs.androidx.core.ktx)
}
