pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
    versionCatalogs {
        create("ui") { from(files("gradle/ui.versions.toml")) }
        create("rust") { from(files("gradle/rust.versions.toml")) }
    }
}
rootProject.name = "AiStudioMobile"
include(":contract", ":designsystem", ":ui", ":rustbridge", ":platform", ":app")
