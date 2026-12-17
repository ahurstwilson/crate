plugins {
    alias(libs.plugins.android.application)
}

// The cloud build sets these. Version code goes up by one with every build, so each
// new APK installs over the old one.
val buildNumber = System.getenv("CRATE_BUILD_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "app.crate"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "app.crate"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // The release key comes from GitHub secrets, decoded by the workflow. Never committed.
    val keystorePath = System.getenv("CRATE_KEYSTORE_PATH")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("CRATE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("CRATE_KEY_ALIAS")
                keyPassword = System.getenv("CRATE_KEY_PASSWORD")
            }
        }
    }

    // Native code is kept packed in the APK (the stems trial's ONNX Runtime is large), so the
    // download stays small; Android unpacks it once when the app is installed.
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystorePath != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(project(":core:ui"))
    implementation(project(":core:audio"))
    implementation(project(":core:storage"))
    implementation(project(":core:bugreport"))
    implementation(project(":core:push"))
    implementation(project(":feature:records"))
    implementation(project(":feature:recorder"))
    implementation(project(":feature:sampler"))
    implementation(project(":feature:editor"))
    implementation(project(":feature:studio"))
    implementation(project(":feature:live"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.ktx)
}
