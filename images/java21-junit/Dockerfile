# syntax=docker/dockerfile:1
# To update base image digests: docker pull <image:tag> && docker image inspect --format '{{index .RepoDigests 0}}' <image:tag>
FROM eclipse-temurin:21-jdk-jammy@sha256:e0c60c487345d1dc9d0fc7b6f0496f3cc941e5132e09296cc17a6decc71b902b

# Architecture specification: doc-sandbox/arquitectura/03-aislamiento.md & 04-ejecutor.md
# Image for java21-junit execution profile (JUnit 5 tests over student code).

ARG IMAGE_VERSION

LABEL maintainer="Grupo 08 - ms-sandbox"
LABEL profile="java21-junit"
LABEL version="${IMAGE_VERSION}"
LABEL org.opencontainers.image.source="https://github.com/2026-P4-BE/tpi-sandbox"
LABEL org.opencontainers.image.description="Sandbox runner execution image for profile java21-junit"

# Install required tools and clean apt caches to minimize image layer size
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        curl \
        ca-certificates \
        tar \
        procps \
        coreutils && \
    rm -rf /var/lib/apt/lists/*

# Create non-privileged sandbox user and group (UID:GID 1000:1000)
RUN groupadd -g 1000 sandbox && \
    useradd -u 1000 -g 1000 -m -d /home/sandbox -s /bin/bash sandbox

# Setup /libs directory (read-only for non-root, owned by root)
# Download junit-platform-console-standalone with strict sha256 verification
RUN mkdir -p /libs && \
    curl -fsSL -o /libs/junit-platform-console-standalone-1.10.2.jar \
        https://repo1.maven.org/maven2/org/junit/platform/junit-platform-console-standalone/1.10.2/junit-platform-console-standalone-1.10.2.jar && \
    echo "a1de557821293ce903c213c694165fff532cf92081bac4238b9e05b35f04f43f  /libs/junit-platform-console-standalone-1.10.2.jar" | sha256sum -c - && \
    chmod 0755 /libs && \
    chmod 0444 /libs/*.jar && \
    chown -R root:root /libs

# H2 embedded database (the same jar and version as images/sql-h2) for a Java exercise whose base is an in-memory H2.
RUN curl -fsSL -o /libs/h2-2.4.240.jar https://repo1.maven.org/maven2/com/h2database/h2/2.4.240/h2-2.4.240.jar && \
    echo "29b70e427cc1c40cdc376283adbb0cc62853073797bb5fe5761f81fe73d57ce0  /libs/h2-2.4.240.jar" | sha256sum -c - && \
    chmod 0444 /libs/*.jar && \
    chown -R root:root /libs

# Download ArchUnit and its dependencies with strict sha256 verification (T-07-16). slf4j-api is the version ArchUnit
# 1.3.0 declares. slf4j-nop is the SLF4J provider: without one, SLF4J prints two warning lines to stderr, and that
# stderr is returned raw to every student (HU-08). Central publishes no .sha256 for slf4j-nop, so its SHA-256 was
# computed from a download whose .sha1 and .md5 match the ones Central publishes.
RUN curl -fsSL -o /libs/archunit-1.3.0.jar \
        https://repo1.maven.org/maven2/com/tngtech/archunit/archunit/1.3.0/archunit-1.3.0.jar && \
    echo "5362404cb595b31bd92a4d0faef40adcc4bd273da0c8811abef7fcc879e7cb26  /libs/archunit-1.3.0.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/archunit-junit5-api-1.3.0.jar \
        https://repo1.maven.org/maven2/com/tngtech/archunit/archunit-junit5-api/1.3.0/archunit-junit5-api-1.3.0.jar && \
    echo "c8f504c709c520e04617b320a7c819294be8d9164cfdcab62764e11f8607e815  /libs/archunit-junit5-api-1.3.0.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/archunit-junit5-engine-api-1.3.0.jar \
        https://repo1.maven.org/maven2/com/tngtech/archunit/archunit-junit5-engine-api/1.3.0/archunit-junit5-engine-api-1.3.0.jar && \
    echo "0c83e4e2747fb1f06e95753954e16b80c10bdf378e9b98bd00c0067f6feb9551  /libs/archunit-junit5-engine-api-1.3.0.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/archunit-junit5-engine-1.3.0.jar \
        https://repo1.maven.org/maven2/com/tngtech/archunit/archunit-junit5-engine/1.3.0/archunit-junit5-engine-1.3.0.jar && \
    echo "0f967428f2f6fa52fbaecfbe46db8b7a694c4ac27a1ebd96dc053aba644f0afe  /libs/archunit-junit5-engine-1.3.0.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/slf4j-api-2.0.12.jar \
        https://repo1.maven.org/maven2/org/slf4j/slf4j-api/2.0.12/slf4j-api-2.0.12.jar && \
    echo "a79502b8abdfbd722846a27691226a4088682d6d35654f9b80e2a9ccacf7ed47  /libs/slf4j-api-2.0.12.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/slf4j-nop-2.0.12.jar \
        https://repo1.maven.org/maven2/org/slf4j/slf4j-nop/2.0.12/slf4j-nop-2.0.12.jar && \
    echo "828d622a52538efd2a460552d8cc345a7a19a9fd686390ced8040e30462897f2  /libs/slf4j-nop-2.0.12.jar" | sha256sum -c - && \
    chmod 0444 /libs/*.jar && \
    chown -R root:root /libs

# Setup /opt/sandbox directory and copy supervisor.sh (Layer 1 isolation entrypoint)
RUN mkdir -p /opt/sandbox
COPY common/supervisor.sh /opt/sandbox/supervisor.sh
# bash-nd: an execute-only copy of bash (mode 0111) that runs supervisor as PID 1. The kernel marks a process that
# executes an unreadable binary as non-dumpable, so the student (same uid) cannot open /proc/1/fd/*, /proc/1/mem
# or /proc/1/environ; without this, /proc/1/fd/1 is a write channel to the container's real stdout that skips
# the 65,536-byte cap (HU-08 CA2).
RUN cp /bin/bash /opt/sandbox/bash-nd && \
    chmod 0111 /opt/sandbox/bash-nd && \
    chmod 0555 /opt/sandbox/supervisor.sh && \
    chown -R root:root /opt/sandbox

# Setup /work directory (mount point for tmpfs with uid=1000, gid=1000)
RUN mkdir -p /work && \
    chown 1000:1000 /work && \
    chmod 0700 /work

# Switch to non-privileged user and working directory
USER 1000:1000
WORKDIR /work

# Default entrypoint for isolation container (PID 1)
ENTRYPOINT ["/opt/sandbox/bash-nd", "/opt/sandbox/supervisor.sh"]
