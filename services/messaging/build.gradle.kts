plugins { id("erp.java-library") }

dependencies {
    implementation(project(":services:tenancy"))
    implementation(libs.spring.boot.starter.kafka)
    implementation(libs.spring.boot.starter.jackson)
    implementation(libs.spring.jdbc)
    implementation(libs.micrometer.tracing)
    implementation(libs.micrometer.core)
}
