# ==============================================================================
# Stage 1: Build the Spring Boot 3.5 / Java 21 application
# ==============================================================================
FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /app

COPY gradlew .
COPY gradle gradle
COPY build.gradle settings.gradle ./
RUN chmod +x gradlew && ./gradlew dependencies --no-daemon

COPY src src
RUN ./gradlew bootJar --no-daemon

# ==============================================================================
# Stage 2: Minimal, Hardened Runtime Image with FFmpeg + FFprobe
# ==============================================================================
FROM eclipse-temurin:21-jre-jammy
WORKDIR /app

RUN apt-get update && \
    apt-get install -y --no-install-recommends ffmpeg curl && \
    apt-get clean && \
    rm -rf /var/lib/apt/lists/* && \
    groupadd -r pinch && useradd -r -g pinch pinch && \
    mkdir -p /tmp/pinch-compression-engine && \
    chown -R pinch:pinch /app /tmp/pinch-compression-engine

COPY --from=build /app/build/libs/*.jar app.jar

USER pinch

EXPOSE 8080

ENV SPRING_PROFILES_ACTIVE=docker
ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0"

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
  CMD curl -fsS http://localhost:${SERVER_PORT:-8080}/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]
