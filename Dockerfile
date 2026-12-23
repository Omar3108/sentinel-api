# ==============================================================================
# SentinelAPI - Multi-stage Dockerfile (Java 21 Alpine + Non-Root User)
# ==============================================================================

# Stage 1: Build artifact
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder
WORKDIR /build

COPY pom.xml .
RUN mvn dependency:go-offline -B

COPY src ./src
RUN mvn clean package -DskipTests -B

# Stage 2: Minimal secure runtime (JRE 21 Alpine + non-root user)
FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S sentinel && adduser -S sentinel -G sentinel

COPY --from=builder --chown=sentinel:sentinel /build/target/*.jar /app/app.jar

USER sentinel

EXPOSE 8081

HEALTHCHECK --interval=30s --timeout=5s --start-period=25s --retries=3 \
  CMD wget -qO- http://localhost:${SERVER_PORT:-8081}/actuator/health | grep -q '"status":"UP"' || exit 1

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
