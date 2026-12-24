pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "BoxPilot"
include(
    ":app",
    ":core:libbox",
    ":core:engine",
    ":core:vpn",
    ":core:designsystem",
    ":feature:home",
    ":feature:nodes",
    ":feature:rules",
    ":feature:activity",
    ":feature:settings",
)
