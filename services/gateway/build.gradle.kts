plugins { id("erp.java-service") }

dependencies {
    implementation(libs.spring.cloud.gateway)
    implementation(libs.spring.boot.starter.jdbc)
    implementation(libs.spring.boot.starter.session.data.redis)  // sessions and rate limits, shared by instances
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.spring.boot.starter.webflux.test)
    implementation(libs.spring.boot.starter.oauth2.client)
    testImplementation(libs.spring.security.test)
    testImplementation(libs.awaitility)
    testImplementation(libs.opentelemetry.sdk.testing)
    testImplementation(libs.spring.boot.micrometer.tracing.test)
    testImplementation(libs.spring.boot.micrometer.metrics.test)
}
