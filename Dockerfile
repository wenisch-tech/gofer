# syntax=docker/dockerfile:1.29

FROM cgr.dev/chainguard/jre:latest
WORKDIR /app

ARG BUILD_DATE
ARG BUILD_VERSION
ARG BUILD_REVISION

LABEL org.opencontainers.image.title="Gofer" \
      org.opencontainers.image.description="Self-extending binary catalog for air-gapped agents, served over MCP and A2A" \
      org.opencontainers.image.url="https://github.com/wenisch-tech/gofer" \
      org.opencontainers.image.source="https://github.com/wenisch-tech/gofer" \
      org.opencontainers.image.authors="Jean-Fabian Wenisch" \
      org.opencontainers.image.licenses="AGPL-3.0" \
      org.opencontainers.image.vendor="wenisch.tech" \
      org.opencontainers.image.version="${BUILD_VERSION}" \
      org.opencontainers.image.revision="${BUILD_REVISION}" \
      org.opencontainers.image.created="${BUILD_DATE}"

ENV JAVA_TOOL_OPTIONS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=60.0 -XX:InitialRAMPercentage=20.0 -XX:+UseG1GC -Djava.security.egd=file:/dev/urandom"

# The H2 database (requests, agents, statistics) and the generated download signing key live here.
# Mount a volume on it, or all of that is lost on every restart.
ENV APP_DATA_DIR=/app/data
# Uploads are staged here before they go to S3; a large binary needs this much free space.
ENV TMPDIR=/tmp

# The directory is created here, owned by the unprivileged user: the base image has no shell to do it, and
# a volume Docker creates on its own for a missing path would belong to root and not be writable.
COPY --chown=65532:65532 docker/data/ /app/data/
COPY --chown=65532:65532 target/gofer-*.jar /app/app.jar

# The base image already runs as this unprivileged user; stating it keeps `runAsNonRoot` checks
# (Kubernetes, Pod Security) happy without having to pass a UID.
USER 65532:65532

VOLUME ["/app/data"]

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
