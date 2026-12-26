rootProject.name = "dreamlint-jetbrains"

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

// The checks live in ../core (pure Kotlin, tested against dreamlint.py).
includeBuild("../core")
