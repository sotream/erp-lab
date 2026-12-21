plugins {
    id("erp.java-library")
    id("org.springframework.boot")
}

val libs = versionCatalogs.named("libs")

dependencies {
    for (lib in listOf("spring-boot-starter-actuator", "micrometer-registry-prometheus", "spring-boot-starter-opentelemetry")) {
        implementation(libs.findLibrary(lib).get())
    }
}

tasks.bootJar { archiveFileName = "app.jar" }
tasks.jar { enabled = false }
