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
    }
}

rootProject.name = "WatchAge"
include(":app")
include(":wear")        // Wear OS app, Tile, complication (spec .kiro/specs/wear)
include(":watchface")   // Watch Face Format face, no code
