# syntax=docker/dockerfile:1
# To update base image digests: docker pull <image:tag> && docker image inspect --format '{{index .RepoDigests 0}}' <image:tag>
FROM eclipse-temurin:21-jdk-jammy@sha256:e0c60c487345d1dc9d0fc7b6f0496f3cc941e5132e09296cc17a6decc71b902b

# Architecture specification: doc-sandbox/arquitectura/03-aislamiento.md
# Image for java21-pmd: Apache PMD analysis ("overloaded classes") over student code, run directly by the agent.

ARG IMAGE_VERSION

LABEL maintainer="Grupo 08 - ms-sandbox"
LABEL profile="java21-pmd"
LABEL version="${IMAGE_VERSION}"
LABEL org.opencontainers.image.source="https://github.com/2026-P4-BE/tpi-sandbox"
LABEL org.opencontainers.image.description="Sandbox runner execution image for profile java21-pmd"

# Install required tools and clean apt caches to minimize image layer size
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        curl \
        ca-certificates \
        tar \
        unzip \
        procps \
        coreutils && \
    rm -rf /var/lib/apt/lists/*

# Create non-privileged sandbox user and group (UID:GID 1000:1000)
RUN groupadd -g 1000 sandbox && \
    useradd -u 1000 -g 1000 -m -d /home/sandbox -s /bin/bash sandbox

# Setup /libs directory (read-only for non-root, owned by root)
# Download and install Apache PMD 7.10.0 with strict sha256 verification
RUN mkdir -p /libs && \
    curl -fsSL -o /tmp/pmd-dist-7.10.0-bin.zip \
        https://github.com/pmd/pmd/releases/download/pmd_releases/7.10.0/pmd-dist-7.10.0-bin.zip && \
    echo "cd676b19dbe87e86f7eed5940a484be2d3ab6a2d1d552e605860ab12fbf05cbb  /tmp/pmd-dist-7.10.0-bin.zip" | sha256sum -c - && \
    unzip -q /tmp/pmd-dist-7.10.0-bin.zip -d /libs && \
    ln -s /libs/pmd-bin-7.10.0 /libs/pmd && \
    ln -s /libs/pmd/bin/pmd /usr/local/bin/pmd && \
    rm -f /tmp/pmd-dist-7.10.0-bin.zip && \
    chmod -R 0755 /libs/pmd-bin-7.10.0 && \
    chown -R root:root /libs

# The entrypoint of the analysis path (no stdin script, no supervisor): the agent runs the image with arguments.
RUN mkdir -p /opt/sandbox
COPY java21-pmd/analyze.sh /opt/sandbox/analyze.sh
RUN chmod 0555 /opt/sandbox/analyze.sh && chown -R root:root /opt/sandbox

ENV PMD_HOME=/libs/pmd \
    PMD_VERSION=7.10.0

# Setup /work directory (mount point for tmpfs with uid=1000, gid=1000)
RUN mkdir -p /work && \
    chown 1000:1000 /work && \
    chmod 0700 /work

# Switch to non-privileged user and working directory
USER 1000:1000
WORKDIR /work

# Contract: images/java21-pmd/README.md
ENTRYPOINT ["/opt/sandbox/analyze.sh"]
