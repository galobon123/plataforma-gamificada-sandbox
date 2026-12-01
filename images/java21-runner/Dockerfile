# syntax=docker/dockerfile:1
# To update base image digests: docker pull <image:tag> && docker image inspect --format '{{index .RepoDigests 0}}' <image:tag>
FROM maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /app

# Copy the pom.xml of every module listed in the root pom
COPY pom.xml .
COPY sql-contract/pom.xml ./sql-contract/
COPY sql-runner/pom.xml ./sql-runner/
COPY messaging-common/pom.xml ./messaging-common/
COPY api/pom.xml ./api/
COPY runner/pom.xml ./runner/
COPY grader-agent/pom.xml ./grader-agent/

# Copy the runner source code
COPY runner/src ./runner/src

# Build the runner module without running tests
RUN mvn -B package -pl runner -am -DskipTests

# Copy runtime dependencies of the runner
# The JUnit Platform is left out on purpose: the suites run against the one in /libs, and a second copy here would put
# two versions on the same classpath.
RUN mvn -B dependency:copy-dependencies -pl runner -am -DincludeScope=runtime \
    -DexcludeGroupIds=org.junit.platform,org.opentest4j,org.apiguardian

# Setup /libs directory with strict sha256 verification (for junit-platform-console-standalone)
RUN mkdir -p /libs && \
    curl -fsSL -o /libs/junit-platform-console-standalone-1.10.2.jar \
        https://repo1.maven.org/maven2/org/junit/platform/junit-platform-console-standalone/1.10.2/junit-platform-console-standalone-1.10.2.jar && \
    echo "a1de557821293ce903c213c694165fff532cf92081bac4238b9e05b35f04f43f  /libs/junit-platform-console-standalone-1.10.2.jar" | sha256sum -c -

# H2 embedded database (the same jar and version as images/sql-h2), so a Java exercise whose base is an in-memory H2 can
# compile and run its tests. Strict sha256, like JUnit. It goes to /opt/runner/lib below because that directory, and not
# /libs, is what RunnerSpec.LIBS puts on the classpath of the compilation and of every suite JVM.
RUN curl -fsSL -o /libs/h2-2.4.240.jar https://repo1.maven.org/maven2/com/h2database/h2/2.4.240/h2-2.4.240.jar && \
    echo "29b70e427cc1c40cdc376283adbb0cc62853073797bb5fe5761f81fe73d57ce0  /libs/h2-2.4.240.jar" | sha256sum -c -

FROM eclipse-temurin:21-jdk-jammy@sha256:e0c60c487345d1dc9d0fc7b6f0496f3cc941e5132e09296cc17a6decc71b902b

ENV LC_ALL=C.UTF-8

ARG IMAGE_VERSION
LABEL maintainer="Grupo 08 - ms-sandbox"
LABEL profile="java21-runner"
LABEL version="${IMAGE_VERSION}"
LABEL org.opencontainers.image.source="https://github.com/2026-P4-BE/tpi-sandbox"
LABEL org.opencontainers.image.description="Sandbox runner execution image for profile java21-runner"

# Create non-privileged sandbox user and group (UID:GID 1000:1000)
RUN groupadd -g 1000 sandbox && \
    useradd -u 1000 -g 1000 -m -d /home/sandbox -s /bin/bash sandbox

# Setup /libs directory with junit-platform-console-standalone copied from build stage
RUN mkdir -p /libs
COPY --from=build /libs/junit-platform-console-standalone-1.10.2.jar /libs/
RUN chmod 0755 /libs && \
    chmod 0444 /libs/*.jar && \
    chown -R root:root /libs

# Setup /opt/runner/lib for runner and its dependencies
RUN mkdir -p /opt/runner/lib && \
    chown -R root:root /opt/runner/lib && \
    chmod 0755 /opt/runner/lib

# Copy runner jar and dependencies from build stage
COPY --from=build /app/runner/target/runner-*.jar /opt/runner/lib/runner.jar
COPY --from=build /app/runner/target/dependency/*.jar /opt/runner/lib/
COPY --from=build /libs/h2-2.4.240.jar /opt/runner/lib/h2-2.4.240.jar
RUN chmod 0444 /opt/runner/lib/*.jar && chown root:root /opt/runner/lib/*.jar

# Setup /work directory (mount point for tmpfs with uid=1000, gid=1000)
RUN mkdir -p /work && \
    chown 1000:1000 /work && \
    chmod 0700 /work

USER 1000:1000
WORKDIR /work

# -Xmx64m caps the runner JVM so the suite JVM (SUITE_HEAP_MB) fits in the container: the runner only copies files
# and reads the results, it does not run student code. The agent reserves memory for it (RunnerSpec.RUNNER_RESERVE_MB).
ENTRYPOINT ["java", "-Xmx64m", "-XX:+ExitOnOutOfMemoryError", "-Djava.io.tmpdir=/work", "-cp", "/opt/runner/lib/*", "ar.edu.utn.frc.tup.p4.runner.RunnerMain"]
