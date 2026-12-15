pluginManagement {
    repositories {
        google()
        // Google's copy of Maven Central comes first: Maven Central itself
        // turns CI runners away with "too many requests" often enough to fail builds.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralGoogleMirror"
        }
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google's copy of Maven Central comes first: Maven Central itself
        // turns CI runners away with "too many requests" often enough to fail builds.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralGoogleMirror"
        }
        mavenCentral()
    }
}

rootProject.name = "AndroidDynamicIsland"
include(":app")
