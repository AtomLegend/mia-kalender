FROM node:22-bookworm-slim AS frontend
WORKDIR /source/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM eclipse-temurin:21-jdk-jammy AS backend
WORKDIR /source
COPY gradlew build.gradle.kts settings.gradle.kts ./
COPY gradle/ gradle/
COPY src/ src/
COPY --from=frontend /source/frontend/dist/ frontend/dist/
RUN bash gradle/run-with-maven-retry.sh bootJar copyOtelAgent

FROM eclipse-temurin:21-jre-jammy AS java-runtime
FROM postgres:17-bookworm
LABEL ch.miakalender.otel-agent="true"
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system mia && useradd --system --gid mia mia \
    && install -d -m 0750 -o mia -g mia /var/lib/mia-backups /var/log/mia-backup
COPY --from=java-runtime /opt/java/openjdk /opt/java/openjdk
ENV JAVA_HOME=/opt/java/openjdk
ENV PATH=/opt/java/openjdk/bin:$PATH
WORKDIR /app
COPY --from=backend /source/build/libs/mia-kalender.jar ./mia-kalender.jar
COPY --from=backend /source/build/otel/agent.jar ./otel-agent.jar
USER mia
EXPOSE 8080
STOPSIGNAL SIGTERM
HEALTHCHECK --interval=10s --timeout=4s --start-period=25s --retries=6 \
    CMD ["curl", "--fail", "--silent", "http://127.0.0.1:8080/actuator/health"]
ENTRYPOINT ["java", "-jar", "/app/mia-kalender.jar"]
CMD []
