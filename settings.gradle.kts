pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "kweave"

include(":kweave-core")
include(":kweave-kuikly-core")
include(":kweave-components")
include(":kweave-kuikly-compose")
include(":kweave-dsl-builder")
include(":kweave-sample")
