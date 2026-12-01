# syntax=docker/dockerfile:1
# Skeleton of a supervised image. Copy this folder to images/<language><version>-<framework>/, replace every
# <PLACEHOLDER> and follow docs/app_doc/agregar-un-lenguaje.md. Build context: images/ (it copies common/supervisor.sh).
FROM <BASE_IMAGE>@sha256:<DIGEST>

# GNU tar escapes non-ASCII names in the listing supervisor.sh validates unless the locale is UTF-8.
ENV LANG=C.UTF-8 \
    LC_ALL=C.UTF-8

LABEL profile="<PROFILE_ID>" \
    org.opencontainers.image.source="https://github.com/2026-P4-BE/tpi-sandbox"

USER root
# supervisor.sh needs bash, tar, pgrep/pkill (procps) and timeout, stat, stdbuf, od, base64 (coreutils).
# The sandbox user owns UID:GID 1000:1000 alone: reuse it if the base image already has it.
RUN apt-get update \
 && apt-get install -y --no-install-recommends bash tar procps coreutils \
 && rm -rf /var/lib/apt/lists/* \
 && (getent group 1000 >/dev/null || groupadd --gid 1000 sandbox) \
 && (getent passwd 1000 >/dev/null || useradd --uid 1000 --gid 1000 --create-home sandbox)

# The container runs with --network none: install the test framework and every dependency in /libs now, with pinned
# versions, and fail the build if the installed version is not the expected one. Every file copied here must be
# listed in images/.dockerignore.
COPY <IMAGE_FOLDER>/libs/ /libs/
RUN <INSTALL_AND_VERIFY_THE_FRAMEWORK_IN_LIBS>

# Layer 1 isolation: supervisor.sh runs as PID 1 under an execute-only copy of bash, which makes PID 1 non-dumpable
# so student code (same UID) cannot open /proc/1/fd/*.
COPY common/supervisor.sh /opt/sandbox/supervisor.sh
RUN chmod -R a-w,a+rX /libs \
 && cp /bin/bash /opt/sandbox/bash-nd \
 && chmod 0111 /opt/sandbox/bash-nd \
 && chmod 0555 /opt/sandbox/supervisor.sh \
 && chown -R root:root /libs /opt/sandbox \
 && mkdir -p /work \
 && chown 1000:1000 /work \
 && chmod 0700 /work

USER 1000:1000
WORKDIR /work
ENTRYPOINT ["/opt/sandbox/bash-nd", "/opt/sandbox/supervisor.sh"]
CMD []
