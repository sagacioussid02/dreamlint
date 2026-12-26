// DreamLint for JetBrains IDEs (IntelliJ IDEA, PyCharm, WebStorm, …).
// Build: gradle buildPlugin  → build/distributions/dreamlint-jetbrains-<version>.zip
// Try it: gradle runIde
plugins {
    id("java")
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "dev.dreamlint"
version = "0.1.0"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    implementation("dev.dreamlint:dreamlint-core:0.1.0") {
        exclude(group = "org.jetbrains.kotlin")
    }
    intellijPlatform {
        intellijIdeaCommunity("2025.1")
        bundledPlugin("org.intellij.plugins.markdown")
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // IntelliJ 2025.1 ships Kotlin 2.1's standard library.
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_1)
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_1)
    }
}

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        version = project.version.toString()
        ideaVersion {
            sinceBuild = "251"
        }
    }
}
