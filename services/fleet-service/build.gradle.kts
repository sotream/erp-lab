plugins { id("erp.java-service") }

dependencies {
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.data.jpa)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.oauth2.resource.server)
    implementation(libs.spring.boot.starter.kafka)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.flyway.postgresql)
    implementation(project(":services:messaging"))
    implementation(project(":services:tenancy"))
    runtimeOnly(libs.postgresql)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.kafka)
    testImplementation(libs.awaitility)
    testImplementation(libs.opentelemetry.sdk.testing)
    testImplementation(libs.spring.boot.micrometer.tracing.test)
    testImplementation(libs.spring.boot.micrometer.metrics.test)
}

// The logging system is process-global: whichever test context starts first fixes the console format. The
// structured-line test needs ECS, so every fleet test context runs with it (other tests read lines via appenders).
tasks.test { systemProperty("logging.structured.format.console", "ecs") }
