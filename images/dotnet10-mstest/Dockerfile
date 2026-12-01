# syntax=docker/dockerfile:1
ARG BASE_IMAGE=mcr.microsoft.com/dotnet/sdk@sha256:0eeb52c76e35a5431ca707ad2bc75e38006a05393045d8532ae44c15d9474523
FROM ${BASE_IMAGE}
ARG BASE_IMAGE
ENV LANG=C.UTF-8 LC_ALL=C.UTF-8 \
    DOTNET_CLI_TELEMETRY_OPTOUT=1 DOTNET_CLI_UI_LANGUAGE=en-US DOTNET_NOLOGO=1
LABEL profile="dotnet10-mstest" \
    org.opencontainers.image.source="https://github.com/2026-P4-BE/tpi-sandbox" \
    org.tpi.nuget.efcore-sqlite="10.0.12"
USER root
RUN case "$BASE_IMAGE" in *@sha256:*) ;; *) exit 1 ;; esac \
 && test "$(dotnet --version)" = 10.0.401 \
 && apt-get update \
 && apt-get install -y --no-install-recommends bash tar procps coreutils \
 && rm -rf /var/lib/apt/lists/* \
 && (getent group 1000 >/dev/null || groupadd --gid 1000 sandbox) \
 && (getent passwd 1000 >/dev/null || useradd --uid 1000 --gid 1000 --create-home sandbox)
WORKDIR /opt/cache-project
COPY dotnet10-mstest/restore/ ./
RUN NUGET_PACKAGES=/libs/nuget dotnet restore tests/hidden/HiddenTests.csproj \
        --locked-mode --configfile NuGet.Config -p:NuGetAudit=false
# Same cache, same lock discipline, for the service project of the web runner (adds the EF Core SQLite packages).
RUN NUGET_PACKAGES=/libs/nuget dotnet restore web/Exercise.csproj \
        --locked-mode --configfile NuGet.Config -p:NuGetAudit=false
COPY dotnet10-mstest/NuGet.Config dotnet10-mstest/restore/global.json /libs/
COPY dotnet10-mstest/restore/src/Exercise/Exercise.csproj /libs/Exercise.csproj
COPY dotnet10-mstest/restore/src/Exercise/packages.lock.json /libs/Exercise.packages.lock.json
# Service project of the web runner (EF Core SQLite 10.0.12, locked); the runner copies it instead of generating one.
COPY dotnet10-mstest/restore/web/Exercise.csproj /libs/WebExercise.csproj
COPY dotnet10-mstest/restore/web/packages.lock.json /libs/WebExercise.packages.lock.json
COPY common/supervisor.sh /opt/sandbox/supervisor.sh
RUN chmod -R a-w,a+rX /libs \
 && cp /bin/bash /opt/sandbox/bash-nd \
 && chmod 0111 /opt/sandbox/bash-nd \
 && chmod 0555 /opt/sandbox/supervisor.sh \
 && chown -R root:root /libs /opt/sandbox \
 && mkdir -p /work \
 && chown 1000:1000 /work \
 && chmod 0700 /work \
 && rm -rf /tmp \
 && ln -s /work/tmp /tmp
USER 1000:1000
WORKDIR /work
ENTRYPOINT ["/opt/sandbox/bash-nd", "/opt/sandbox/supervisor.sh"]
CMD []
