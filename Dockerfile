# Build stage: Gradle wrapper with the JDK the toolchain asks for.
FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
COPY config config
COPY detekt-rules detekt-rules
COPY server server
RUN ./gradlew :server:installDist --no-daemon --no-configuration-cache --console=plain

# Runtime stage: JRE only, unprivileged user.
FROM eclipse-temurin:25-jre-noble
RUN useradd --system --uid 10001 --no-create-home huddle \
    && mkdir -p /var/lib/huddle && chown huddle /var/lib/huddle
COPY --from=build /src/server/build/install/server /opt/hub
USER huddle
# Listen on all interfaces inside the container. The hub refuses to start without HUDDLE_TOKEN in that case.
# Waiting messages go to /var/lib/huddle; mount a volume there so they survive a new container.
ENV HUDDLE_HOST=0.0.0.0 \
    HUDDLE_PORT=7350 \
    HUDDLE_DATA_DIR=/var/lib/huddle
EXPOSE 7350
ENTRYPOINT ["/opt/hub/bin/server"]
