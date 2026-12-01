# syntax=docker/dockerfile:1
FROM maven:3.9.16-eclipse-temurin-21-noble@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /build
COPY pom.xml .
COPY messaging-common/pom.xml messaging-common/
COPY api/pom.xml api/
COPY runner/pom.xml runner/
COPY grader-agent/pom.xml grader-agent/
COPY sql-contract/pom.xml sql-contract/
COPY sql-runner/pom.xml sql-runner/
COPY sql-contract/src sql-contract/src
COPY sql-runner/src sql-runner/src
RUN mvn -B -pl sql-runner -am package dependency:copy-dependencies -DskipTests -DincludeScope=runtime

FROM eclipse-temurin:21-jre-jammy@sha256:9603446cf51296842eab342514857cf7ab55a8891cd564e6c68ec237fae65a16
LABEL org.opencontainers.image.source="https://github.com/2026-P4-BE/tpi-sandbox" \
      sql.engine="h2-2.4.240-mssql-v1"
USER root
RUN for tool in bash tar timeout ps awk stat base64; do command -v "$tool" || exit 1; done \
 && (getent group 1000 >/dev/null || groupadd --gid 1000 sandbox) \
 && (getent passwd 1000 >/dev/null || useradd --uid 1000 --gid 1000 --create-home sandbox) \
 && mkdir -p /libs /opt/sandbox /work \
 && chown 1000:1000 /work \
 && chmod 0700 /work
COPY --from=build /build/sql-runner/target/sql-runner-*.jar /libs/sql-runner.jar
COPY --from=build /build/sql-runner/target/dependency/*.jar /libs/
COPY images/common/supervisor.sh /opt/sandbox/supervisor.sh
RUN echo '29b70e427cc1c40cdc376283adbb0cc62853073797bb5fe5761f81fe73d57ce0  /libs/h2-2.4.240.jar' | sha256sum -c - \
 && cp /bin/bash /opt/sandbox/bash-nd \
 && chmod -R a-w,a+rX /libs \
 && chmod 0111 /opt/sandbox/bash-nd \
 && chmod 0555 /opt/sandbox/supervisor.sh \
 && chown -R root:root /libs /opt/sandbox
USER 1000:1000
WORKDIR /work
ENTRYPOINT ["/opt/sandbox/bash-nd", "/opt/sandbox/supervisor.sh"]
CMD []
