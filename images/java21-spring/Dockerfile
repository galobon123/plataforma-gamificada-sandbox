# syntax=docker/dockerfile:1
# To update base image digests: docker pull <image:tag> && docker image inspect --format '{{index .RepoDigests 0}}' <image:tag>
#
# Runner image for a Spring Boot exercise. The student project is compiled with javac against the jar set this image
# carries and its hidden tests boot the application inside the same JVM: no Maven, no network, no dependency cache and
# no second process at grading time. Measured on a real Spring Boot 4.0.9 exercise: compile 4-5 s, suite 18 s wall,
# 265 MB peak RSS, 25 s of CPU, which is why the CPU budget of this profile is far above the plain Java one.

FROM maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS deps
WORKDIR /deps

# Only the closure is resolved; there are no sources to compile.
COPY images/java21-spring/pom.xml .
# The JUnit Platform is left out on purpose: the suites run against the one in /opt/spring/lib, and a second copy here
# would put two versions of the same classes on the classpath.
RUN mvn -B -q dependency:copy-dependencies \
        -DincludeScope=test \
        -DexcludeGroupIds=org.junit.platform,org.opentest4j,org.apiguardian \
        -DoutputDirectory=/deps/lib

FROM eclipse-temurin:21-jdk-jammy@sha256:e0c60c487345d1dc9d0fc7b6f0496f3cc941e5132e09296cc17a6decc71b902b

ENV LANG=C.UTF-8 LC_ALL=C.UTF-8

ARG IMAGE_VERSION
LABEL maintainer="Grupo 08 - ms-sandbox"
LABEL profile="java21-spring"
LABEL version="${IMAGE_VERSION}"
LABEL org.opencontainers.image.source="https://github.com/2026-P4-BE/tpi-sandbox"
LABEL org.opencontainers.image.description="Sandbox runner image for a Spring Boot web exercise"

RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        curl \
        ca-certificates \
        tar \
        procps \
        coreutils && \
    rm -rf /var/lib/apt/lists/*

RUN groupadd -g 1000 sandbox && \
    useradd -u 1000 -g 1000 -m -d /home/sandbox -s /bin/bash sandbox

# The jar set of a Spring Boot exercise, from the build stage.
RUN mkdir -p /opt/spring/lib
COPY --from=deps /deps/lib/*.jar /opt/spring/lib/

# The launcher. Spring Boot 4 ships JUnit Jupiter 6, so the 1.10.2 launcher of the plain Java image is not compatible.
RUN curl -fsSL -o /opt/spring/lib/junit-platform-console-standalone-6.0.3.jar \
        https://repo1.maven.org/maven2/org/junit/platform/junit-platform-console-standalone/6.0.3/junit-platform-console-standalone-6.0.3.jar && \
    echo "3ba0d6150af79214a1411f9ea2fbef864eef68b68c89a17f672c0b89bff9d3a2  /opt/spring/lib/junit-platform-console-standalone-6.0.3.jar" | sha256sum -c -

RUN chmod 0755 /opt/spring && \
    chmod 0444 /opt/spring/lib/*.jar && \
    chown -R root:root /opt/spring

# Layer 1 isolation entrypoint.
RUN mkdir -p /opt/sandbox
COPY images/common/supervisor.sh /opt/sandbox/supervisor.sh
RUN cp /bin/bash /opt/sandbox/bash-nd && \
    chmod 0111 /opt/sandbox/bash-nd && \
    chmod 0555 /opt/sandbox/supervisor.sh && \
    chown -R root:root /opt/sandbox

RUN mkdir -p /work && \
    chown 1000:1000 /work && \
    chmod 0700 /work

USER 1000:1000
WORKDIR /work

ENTRYPOINT ["/opt/sandbox/bash-nd", "/opt/sandbox/supervisor.sh"]
