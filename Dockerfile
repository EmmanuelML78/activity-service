# syntax=docker/dockerfile:1

# ---- Build stage: compile and package with the Maven wrapper ----------------------------
FROM eclipse-temurin:25-jdk-alpine AS build
WORKDIR /workspace

# Copy the build definition first so dependency downloads are cached between builds
# as long as pom.xml does not change.
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src/ src/
# Tests need Docker (Testcontainers), so they run in CI / locally, not inside the image build.
RUN ./mvnw -B -q package -DskipTests \
    && java -Djarmode=tools -jar target/activity-service.jar extract --layers --launcher --destination extracted

# ---- Runtime stage: JRE only, non-root user, layered jar --------------------------------
FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S app && adduser -S app -G app
USER app
WORKDIR /app

# Layers ordered from least to most frequently changing, so a code change only
# rebuilds the small "application" layer.
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./

EXPOSE 8081 8091
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "org.springframework.boot.loader.launch.JarLauncher"]
