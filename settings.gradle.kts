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
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "fyre-jetpack"
include(":fyre-bridge")
include(":fyre-jetpack")
include(":fyre-location")
include(":fyre-motion")
include(":fyre-notifications")
include(":fyre-showcase-kit")
include(":app")
include(":app-wear")
include(":fyre-starter")
project(":fyre-starter").projectDir = file("Example/FyreStarter")
