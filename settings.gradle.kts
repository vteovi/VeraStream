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

rootProject.name = "VeraStream"

include(":app")
include(":core:model")
include(":core:common")
include(":core:ui")
include(":core:network")
include(":core:database")
include(":core:datastore")
include(":thirdparty:catvod")
include(":thirdparty:chaquo")
include(":thirdparty:quickjs")
include(":thirdparty:js")
include(":data:source")
include(":data:library")
include(":feature:home")
include(":feature:browse")
include(":feature:search")
include(":feature:detail")
include(":feature:player")
include(":feature:settings")
include(":feature:library")
include(":feature:sync")
