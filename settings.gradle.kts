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
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.PREFER_PROJECT)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "worldwind-draw-engine"
include(":core")
include(":wwk-adapter")
include(":serialization")
include(":boolean-ops")
include(":morph")
include(":measure")
include(":timeline")
include(":demo")
include(":demo-multiplatform")
