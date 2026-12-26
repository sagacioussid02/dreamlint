// DreamLint's checks in Kotlin, shared by the JetBrains plugin (../plugin).
// Pure JVM: no IntelliJ dependency, so it builds and tests anywhere.
plugins {
    kotlin("jvm") version "2.1.20"
}

group = "dev.dreamlint"
version = "0.1.0"

kotlin {
    jvmToolchain(21)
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
