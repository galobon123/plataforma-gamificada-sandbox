# syntax=docker/dockerfile:1
# Image of the grader-agent (HU-3.2-T7). It runs inside the grading job of
# GitHub Actions; HU-6.1 publishes it to GHCR and the job pulls it by digest.
#
# Build from the repository root, since the agent depends on the runner module:
#   docker build -f grader-agent/Dockerfile -t grader-agent .
#
# The job passes only GRADER_JOB_ID, GRADER_API_BASE_URL and one token source:
# either GRADER_JOB_TOKEN, the per-job token Jenkins passes as a masked parameter
# (JobTokenCredentialProvider), or the two ACTIONS_ID_TOKEN_REQUEST_* variables
# (GitHubActionsCredentialProvider). Both at once is refused. The token never
# reaches the runner container, which starts with an empty environment.
# Exit code 2 means a configuration error.
#
# To update base image digests: docker pull <image:tag> && docker image inspect --format '{{index .RepoDigests 0}}' <image:tag>
FROM maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /app

# Copy the pom.xml of every module listed in the root pom
COPY pom.xml .
COPY messaging-common/pom.xml ./messaging-common/
COPY api/pom.xml ./api/
COPY runner/pom.xml ./runner/
COPY grader-agent/pom.xml ./grader-agent/
COPY sql-contract/pom.xml ./sql-contract/
COPY sql-runner/pom.xml ./sql-runner/

COPY runner/src ./runner/src
COPY sql-contract/src ./sql-contract/src
COPY sql-runner/src ./sql-runner/src
COPY grader-agent/src ./grader-agent/src

# One invocation, so the reactor hands the freshly built runner jar to copy-dependencies
RUN mvn -B package dependency:copy-dependencies -pl grader-agent -am -DskipTests -DincludeScope=runtime

FROM gcr.io/distroless/java21-debian12:nonroot@sha256:7e37784d94dccbf5ccb195c73b295f5ad00cd266512dfbac12eb9c3c28f8077d

ENV LC_ALL=C.UTF-8

ARG IMAGE_VERSION
# Commit the image was built from: docker build --build-arg GIT_COMMIT=$(git rev-parse HEAD) ... (unknown when not given).
ARG GIT_COMMIT=unknown
LABEL maintainer="Grupo 08 - ms-sandbox"
LABEL version="${IMAGE_VERSION}"
LABEL org.opencontainers.image.revision="${GIT_COMMIT}"
LABEL org.opencontainers.image.source="https://github.com/2026-P4-BE/tpi-sandbox"
LABEL org.opencontainers.image.description="Sandbox grader-agent: runs the runner, normalizes its result and publishes it"

COPY --from=build /app/grader-agent/target/grader-agent-*.jar /opt/agent/lib/grader-agent.jar
COPY --from=build /app/grader-agent/target/dependency/*.jar /opt/agent/lib/

# Distroless nonroot: uid 65532, no shell, CA certificates for the https calls.
# Read by AgentMain to log the build at startup; the runner container starts with an empty environment.
ENV SANDBOX_BUILD_COMMIT=${GIT_COMMIT}
USER 65532:65532

ENTRYPOINT ["/usr/bin/java", "-XX:+ExitOnOutOfMemoryError", "-cp", "/opt/agent/lib/*", "ar.edu.utn.frc.tup.p4.agent.AgentMain"]
