rootProject.name = "write"

pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google()
    }
}

include(":link", ":core", ":desktopApp")
// The Android app needs the Android SDK; desktop-only builds (and the Windows CI job) skip it with WRITE_SKIP_ANDROID=1.
if (System.getenv("WRITE_SKIP_ANDROID") != "1") include(":androidApp")
