ARG JOBOS_COMPILER_BASE=compiler-online

# --- Build stage ---
FROM gradle:8.9-jdk21-alpine AS build
WORKDIR /app

COPY build.gradle.kts settings.gradle.kts ./
# Persist resolved Gradle artifacts across transient dependency-host DNS failures.
# BuildKit cache mounts do not become part of the runtime image or ship project data.
RUN --mount=type=cache,target=/root/.gradle gradle dependencies --no-daemon

COPY src src
RUN --mount=type=cache,target=/root/.gradle gradle clean test bootJar --no-daemon

# --- Compiler runtime (independent of the Java source and JAR) ---
FROM eclipse-temurin:21-jre-alpine AS compiler-online
WORKDIR /app
RUN apk add --no-cache curl pandoc \
    && curl --proto '=https' --tlsv1.2 -fsSL https://drop-sh.fullyjustified.net | sh \
    && mv ./tectonic /usr/local/bin/tectonic \
    && apk del curl
RUN addgroup -S jobos && adduser -S jobos -G jobos
USER jobos
COPY compiler-check.tex /tmp/compiler-check.tex
RUN tectonic --untrusted /tmp/compiler-check.tex

# Offline builds may supply an explicitly verified, locally available compiler image.
# Both paths must pass the same network-disabled PDF and DOCX check.
FROM ${JOBOS_COMPILER_BASE} AS runtime
WORKDIR /app
USER jobos
COPY compiler-check.tex /tmp/compiler-check.tex
RUN --network=none set -eu; \
    d="$(mktemp -d)"; \
    cp /tmp/compiler-check.tex "$d/check.tex"; \
    tectonic --untrusted --only-cached "$d/check.tex"; \
    pandoc --sandbox "$d/check.tex" -o "$d/check.docx"; \
    test -s "$d/check.pdf"; test -s "$d/check.docx"; \
    rm -rf "$d"
COPY --from=build --chown=jobos:jobos /app/build/libs/jobos-core-api.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "app.jar"]
