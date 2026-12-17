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
    versionCatalogs {
        create("ui") {
            from(files("gradle/ui.versions.toml"))
        }
        create("rust") {
            from(files("gradle/rust.versions.toml"))
        }
    }
}

rootProject.name = "AiStudioMobile"

include(":contract")
include(":rustbridge")
include(":designsystem")
include(":ui")
include(":platform")
include(":app")
