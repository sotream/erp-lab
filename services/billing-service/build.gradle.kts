plugins { id("erp.java-service") }

dependencies {
    implementation(project(":services:messaging"))
    implementation(project(":services:tenancy"))
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.restclient) // Boot 4: the injectable RestClient.Builder, with observation
    implementation(libs.spring.boot.starter.data.jpa)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.kafka) // needed now: the Kafka container's @ServiceConnection
    implementation(libs.spring.boot.starter.oauth2.client)
    implementation(libs.spring.boot.starter.oauth2.resource.server)
    implementation(libs.spring.boot.starter.jackson)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.kafka)
    testImplementation(libs.awaitility)
    testImplementation(libs.opentelemetry.sdk.testing)
    testImplementation(libs.spring.boot.micrometer.tracing.test)
    testImplementation(libs.spring.boot.micrometer.metrics.test)
}
