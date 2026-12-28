pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("androidx.*")
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("androidx.*")
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
            }
        }
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "NoteTaking"
include(
    ":app",
    ":core:contracts",
    ":core:document",
    ":data:library",
    ":data:transfer",
    ":format:xopp",
    ":engine:image",
    ":engine:ink",
    ":engine:recognition",
    ":engine:pdf",
    ":engine:text",
    ":feature:editor",
    ":feature:library",
    ":feature:settings",
)
