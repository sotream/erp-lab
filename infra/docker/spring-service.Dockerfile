# Build from repo root: docker build -f infra/docker/spring-service.Dockerfile --build-arg SERVICE=gateway .
FROM eclipse-temurin:25-jdk AS build
ARG SERVICE
WORKDIR /repo
COPY . .
RUN --mount=type=cache,target=/root/.gradle,sharing=locked ./gradlew :services:${SERVICE}:bootJar --no-daemon \
 && cp services/${SERVICE}/build/libs/app.jar /tmp/app.jar \
 && java -Djarmode=tools -jar /tmp/app.jar extract --layers --launcher --destination /tmp/extracted

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /tmp/extracted/dependencies/ ./
COPY --from=build /tmp/extracted/spring-boot-loader/ ./
COPY --from=build /tmp/extracted/snapshot-dependencies/ ./
COPY --from=build /tmp/extracted/application/ ./
USER app
EXPOSE 8080
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
