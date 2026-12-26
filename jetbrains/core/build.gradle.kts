// DreamLint's checks in Kotlin, shared by the JetBrains plugin (../plugin).
// Pure JVM: no IntelliJ dependency, so it builds and tests anywhere.
plugins {
    kotlin("jvm") version "2.4.21"
}

group = "dev.dreamlint"
version = "0.1.0"

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // The plugin runs on IntelliJ 2025.1, which ships Kotlin 2.1's standard library.
        apiVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_1)
        languageVersion.set(org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_1)
    }
}

dependencies {
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    // ParityTest runs ../../dreamlint.py; point it elsewhere with -Pdreamlint.py=…
    systemProperty("dreamlint.py", (findProperty("dreamlint.py") ?: file("../../dreamlint.py").absolutePath).toString())
    systemProperty("dreamlint.examples", file("../../examples/memory").absolutePath)
}
