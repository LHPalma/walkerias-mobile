pluginManagement {
    repositories {
        google()
        // Espelho público do Maven Central mantido pelo Google (evita limite de acessos do Central).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Espelho público do Maven Central mantido pelo Google (evita limite de acessos do Central).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "Walkerias"
include(":app")
