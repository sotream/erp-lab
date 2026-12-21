pluginManagement {
    includeBuild("build-logic")
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "erp-lab"

file("services").listFiles()
    ?.filter { it.isDirectory && file("${it.path}/build.gradle.kts").exists() }
    ?.sortedBy { it.name }
    ?.forEach { include(":services:${it.name}") }
