pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "Crate"

// The app shell
include(":app")
// Shared parts
include(":core:audio")      // C++ audio engine on Oboe, gear status, 30 s audio memory
include(":core:storage")    // the user's folder, project files, safe saving
include(":core:bugreport")  // bug report button, shake, crash capture
// The six tools (empty for now; each is built in its own session)
include(":feature:records")
include(":feature:recorder")
include(":feature:sampler")
include(":feature:editor")
include(":feature:studio")
include(":feature:live")
