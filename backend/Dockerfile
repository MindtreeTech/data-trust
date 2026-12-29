# syntax=docker/dockerfile:1
# ---- build ----
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src/ src/
RUN ./mvnw -B package -DskipTests && cp target/datatrust-backend-*.jar /src/app.jar

# ---- runtime ----
FROM eclipse-temurin:25-jre
# curl is used by the docker-compose / container healthcheck (/actuator/health/readiness)
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system --gid 10001 datatrust \
 && useradd --system --uid 10001 --gid datatrust --home-dir /app --shell /usr/sbin/nologin datatrust
WORKDIR /app
COPY --from=build --chown=datatrust:datatrust /src/app.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError" \
    SERVER_PORT=8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=5 \
  CMD curl -fsS http://localhost:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
