pluginManagement {
    repositories {
        google()
        // Google's copy of Central first here too: Central itself sometimes refuses with "too many requests" (429)
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Maven Central sometimes redirects big files to a mirror; Google's copy of Central serves them directly
        maven("https://maven-central.storage-download.googleapis.com/maven2")
        mavenCentral()
    }
}
rootProject.name = "mirror-tv"
include(":app")
