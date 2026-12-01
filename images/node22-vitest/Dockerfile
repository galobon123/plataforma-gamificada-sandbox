# syntax=docker/dockerfile:1
# To update base image digests: docker pull <image:tag> && docker image inspect --format '{{index .RepoDigests 0}}' <image:tag>
FROM node:22-bookworm-slim@sha256:de170b39439eb0e5a3444ad7d60b015614a381e10fecae2e30ec9e735122f38d

# Architecture specification: doc-sandbox/arquitectura/03-aislamiento.md & 04-ejecutor.md
# Image for node22-vitest execution profile (Vitest tests over student JavaScript code). Mirror of java21-junit.

ARG IMAGE_VERSION

# UTF-8 locale, as the Temurin base image of java21-junit sets it (LANG/LC_ALL=en_US.UTF-8). Without it GNU tar escapes the
# non-ASCII bytes of a file name as octal in the listing that supervisor.sh validates, and a bundle with a name like
# "año.txt" would be rejected. C.UTF-8 ships with Debian, there is no locale to generate.
ENV LANG=C.UTF-8 \
    LC_ALL=C.UTF-8

LABEL maintainer="Grupo 08 - ms-sandbox"
LABEL profile="node22-vitest"
LABEL version="${IMAGE_VERSION}"
LABEL org.opencontainers.image.source="https://github.com/2026-P4-BE/tpi-sandbox"
LABEL org.opencontainers.image.description="Sandbox runner execution image for profile node22-vitest"

# Install required tools and clean apt caches to minimize image layer size.
# tar, coreutils (timeout, stat, stdbuf, od, base64) and bash come with the base image; procps gives pgrep/pkill
# to supervisor.sh. ca-certificates is only needed by `npm ci` below, which purges it in the same RUN: the final image carries no CA bundle.
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        ca-certificates \
        tar \
        procps \
        coreutils && \
    rm -rf /var/lib/apt/lists/*

# Create non-privileged sandbox user and group (UID:GID 1000:1000). The base image already ships the user "node"
# with exactly that UID:GID: remove it so the sandbox user is the only owner of 1000.
RUN userdel -r node && \
    groupadd -g 1000 sandbox && \
    useradd -u 1000 -g 1000 -m -d /home/sandbox -s /bin/bash sandbox

# Setup /libs directory (read-only for non-root, owned by root): the equivalent of the jars of java21-junit.
# Vitest and every transitive dependency are installed here at build time, because the container runs with
# --network none: there is no npm install at run time. package-lock.json pins the exact version and the integrity
# (sha512) of every package, `npm ci` fails if the lock and package.json disagree or a hash does not match.
# --ignore-scripts: no package runs code during the install (the native binaries come as optional dependencies).
COPY node22-vitest/libs/package.json node22-vitest/libs/package-lock.json /libs/
RUN cd /libs && \
    npm ci --ignore-scripts --omit=dev --no-audit --no-fund && \
    node -e "for (const [name,expected] of [['vitest','5.0.3'],['jsdom','31.0.0'],['typescript','5.9.3']]) { const version=require('/libs/node_modules/'+name+'/package.json').version; if (version!==expected) { console.error('unexpected '+name+' '+version); process.exit(1) } }" && \
    echo '3ae902c92cc44dace175c0e69e13a4b0899f6983c6121d76b9ab8dd5795e7675  /libs/node_modules/typescript/lib/typescript.js' | sha256sum -c - && \
    rm -rf /root/.npm /tmp/* && \
    apt-get purge -y --auto-remove ca-certificates
COPY node22-vitest/libs/vitest.config.mjs node22-vitest/libs/oom-reporter.mjs node22-vitest/libs/oom-guard.mjs /libs/
RUN chmod -R a-w,a+rX /libs && \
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

# Default entrypoint for isolation container (PID 1). The base image's CMD ("node") is cleared: it would be passed
# to supervisor.sh as an argument.
ENTRYPOINT ["/opt/sandbox/bash-nd", "/opt/sandbox/supervisor.sh"]
CMD []
