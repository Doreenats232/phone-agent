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
        // Vosk Android (offline speech-recognition fallback for the wake word)
        maven { url = uri("https://alphacephei.com/maven/") }
    }
}

rootProject.name = "PhoneAgent"
include(":app")
