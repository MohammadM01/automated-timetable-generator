# =============================================================================
# iSM Timetables Backend — Multi-Stage Production Dockerfile
# =============================================================================
# Java 21 LTS + Linux glibc (required for Google OR-Tools native JNI libs,
# Apache POI, Apache FOP, and bundled SIL OFL Unicode/Devanagari fonts).
# Runs strictly as non-root UID 10001.
# =============================================================================

# Stage 1: Build executable Spring Boot JAR (reproducible Maven Wrapper build)
FROM eclipse-temurin:21-jdk-jammy AS builder
WORKDIR /build

COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src src
RUN ./mvnw -B -DskipTests package

# Stage 2: Minimal glibc JRE runtime
FROM eclipse-temurin:21-jre-jammy AS runtime

LABEL org.opencontainers.image.title="iSM Timetables Backend" \
      org.opencontainers.image.description="Multi-tenant school timetable scheduling API and CP-SAT engine"

# Create dedicated unprivileged system user/group with writable home for FOP/font caches
RUN groupadd --system --gid 10001 ismapp \
    && useradd --system --uid 10001 --gid ismapp --create-home --home-dir /home/ismapp --shell /usr/sbin/nologin ismapp \
    && mkdir -p /home/ismapp/.fop /home/ismapp/.cache \
    && chown -R ismapp:ismapp /home/ismapp

WORKDIR /app
COPY --from=builder --chown=ismapp:ismapp /build/target/ism-timetables-backend-*.jar /app/app.jar

USER ismapp:ismapp

# Conservative container-aware JVM defaults (overridable via JAVA_TOOL_OPTIONS)
# Leaves headroom for OR-Tools native C++ heap, JNI buffers, and FOP/POI exports.
ENV SPRING_PROFILES_ACTIVE=prod \
    SERVER_PORT=8080 \
    HOME=/home/ismapp \
    JAVA_TOOL_OPTIONS="-XX:+UseContainerSupport -XX:InitialRAMPercentage=20.0 -XX:MaxRAMPercentage=55.0 -XX:MaxDirectMemorySize=64m -XX:+ExitOnOutOfMemoryError -Djava.awt.headless=true -Duser.home=/home/ismapp -Djava.security.egd=file:/dev/urandom"

EXPOSE 8080

# Native bash /dev/tcp health probe (zero extra curl/wget package attack surface)
HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=5 \
    CMD bash -c 'P="${PORT:-${SERVER_PORT:-8080}}"; exec 3<>/dev/tcp/127.0.0.1/"$P" && printf "GET /actuator/health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n" >&3 && grep -q "\"status\":\"UP\"" <&3'

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
