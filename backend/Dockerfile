# syntax=docker/dockerfile:1
# ---- build: Maven + JDK 21 (the pom compiles with release 21)
FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
# dependency layer: only re-resolved when the pom changes
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -DskipTests package \
    && cp target/*.jar /build/app.jar

# ---- run: JRE only, non-root
FROM eclipse-temurin:21.0.13_9-jre
RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --home-dir /app --shell /usr/sbin/nologin app \
    && mkdir -p /app /data/uploads \
    && chown -R app:app /app /data/uploads
WORKDIR /app
COPY --from=build --chown=app:app /build/app.jar /app/app.jar
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError" \
    RFI_STORAGE_DIR=/data/uploads
VOLUME /data/uploads
USER app
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
    CMD curl -fsS http://localhost:8080/actuator/health | grep -q '"status":"UP"' || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
