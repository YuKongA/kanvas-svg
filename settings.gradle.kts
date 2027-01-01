pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "KanvasSVG"
include(":kanvas-svg")
include(":example")
include(":example:android")
include(":kanvas-svg-coil3")
include(":kanvas-svg-coil3-compose")
