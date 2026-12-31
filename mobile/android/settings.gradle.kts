pluginManagement {
    repositories {
        google { content { includeGroupByRegex("com\\.android.*|androidx.*|com\\.google\\.testing.*") } }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google { content { includeGroupByRegex("androidx.*|com\\.android.*|com\\.google\\.android.*|com\\.google\\.testing.*") } }
        mavenCentral()
    }
}
rootProject.name = "Overtone"
include(":app")
