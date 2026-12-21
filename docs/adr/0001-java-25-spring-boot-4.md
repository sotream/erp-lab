# ADR 0001: Java 25 and Spring Boot 4

Status: Accepted, 2026-11-26

## Context

erp-lab is a training project. The original brief asked for Java 21 and Spring Boot 3. The owner chose the latest LTS Java and the current Spring Boot line instead, because the goal is to learn the current stack, not the previous one.

## Decision

Use Java 25 (LTS). The Gradle toolchain requests Java 25, and the foojay resolver provisions it. `.sdkmanrc` pins the same Java version for SDKMAN.

Use these versions, as set in `gradle/libs.versions.toml` and `gradle/wrapper/gradle-wrapper.properties`:

- Spring Boot 4.2.0
- Spring Cloud 2026.0.0
- Dependency management plugin 1.1.7
- Gradle 9.9.2

Use Node 26 (LTS). `.nvmrc` pins it.

Alternative rejected: Java 21 and Spring Boot 3.5. It has more tutorials and more library examples. But Spring Boot 3 is the old line, and the point of this project is to learn the current one.

## Consequences

- Spring Cloud must track the Spring Boot minor version. The Spring Cloud release train supports a range of Boot versions, so a Boot bump may also need a Spring Cloud bump.
- Some libraries and tutorials still target Boot 3 or older. Expect to adapt examples when they lag behind Boot 4.
- Upgrade path: bump the versions in `gradle/libs.versions.toml` and the Spring Cloud train together, then check the Boot and Cloud compatibility matrix before merging.
