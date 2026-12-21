plugins {
    `java-library`
    id("io.spring.dependency-management")
}

val libs = versionCatalogs.named("libs")

java {
    toolchain { languageVersion = JavaLanguageVersion.of(libs.findVersion("java").get().requiredVersion.toInt()) }
}

repositories { mavenCentral() }

dependencyManagement {
    imports {
        mavenBom(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES)
        mavenBom("org.springframework.cloud:spring-cloud-dependencies:${libs.findVersion("spring-cloud").get()}")
    }
    // Kafka client runtime deps; the Boot BOM pins vulnerable versions. Drop when the BOM catches up.
    dependencies {
        dependency("org.xerial.snappy:snappy-java:1.1.10.9")
        dependency("at.yawk.lz4:lz4-java:1.11.4")
    }
}

dependencies {
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> { useJUnitPlatform() }
