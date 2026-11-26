rootProject.name = "chadgram-patches"

pluginManagement {
    repositories {
        mavenLocal()
        // Offline mirror of the two app.morphe artifacts, so a build does not
        // need a GitHub token with the read:packages scope.
        maven { url = uri("${rootDir}/tools/localmaven") }
        gradlePluginPortal()
        google()
        maven { url = uri("https://jitpack.io") }
    }
}

dependencyResolutionManagement {
    repositories {
        mavenLocal()
        maven { url = uri("${rootDir}/tools/localmaven") }
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}

plugins {
    id("app.morphe.patches") version "1.3.2"
}
