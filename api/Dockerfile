# syntax=docker/dockerfile:1
# To update base image digests: docker pull <image:tag> && docker image inspect --format '{{index .RepoDigests 0}}' <image:tag>
FROM maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /app

COPY .mvn .mvn
COPY pom.xml .
COPY messaging-common/pom.xml ./messaging-common/
COPY api/pom.xml ./api/
COPY runner/pom.xml ./runner/
COPY grader-agent/pom.xml ./grader-agent/
COPY sql-contract/pom.xml ./sql-contract/
COPY sql-runner/pom.xml ./sql-runner/

# messaging-common is a local module (not in Maven Central), so we need its
# sources for Maven to install it before resolving api's dependencies.
COPY messaging-common/src ./messaging-common/src
COPY sql-contract/src ./sql-contract/src
COPY sql-runner/src ./sql-runner/src
COPY runner/src ./runner/src
COPY grader-agent/src ./grader-agent/src
RUN mvn -B dependency:go-offline -pl api -am

COPY api/src ./api/src

RUN mvn -B package -pl api -am -DskipTests

FROM gcr.io/distroless/java21-debian12:nonroot@sha256:7e37784d94dccbf5ccb195c73b295f5ad00cd266512dfbac12eb9c3c28f8077d
COPY --from=build /app/api/target/*.jar /app.jar
# Commit the image was built from: docker build --build-arg GIT_COMMIT=$(git rev-parse HEAD) ... (unknown when not given).
# Shown by /actuator/info (info.image.commit).
ARG GIT_COMMIT=unknown
LABEL org.opencontainers.image.revision="${GIT_COMMIT}"
ENV SANDBOX_BUILD_COMMIT=${GIT_COMMIT}
# Exit on OutOfMemoryError so the orchestrator replaces the container instead of
# leaving a degraded JVM running, and size the heap from the container limit.
# JAVA_TOOL_OPTIONS keeps the distroless entrypoint and stays overridable per deployment.
ENV JAVA_TOOL_OPTIONS="-XX:+ExitOnOutOfMemoryError -XX:MaxRAMPercentage=75"
CMD ["/app.jar"]
