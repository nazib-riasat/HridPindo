pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Polar publishes the BLE SDK through JitPack only — there is no Maven
        // Central artifact. Scoped to that one group so a JitPack outage cannot
        // affect resolution of anything else (BLOCK3 §3.8b).
        maven("https://jitpack.io") {
            content { includeGroup("com.github.polarofficial") }
        }
    }
}

rootProject.name = "HridPindo"
include(":app")
include(":shared")
