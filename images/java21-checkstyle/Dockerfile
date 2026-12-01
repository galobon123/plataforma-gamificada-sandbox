# syntax=docker/dockerfile:1
# To update base image digests: docker pull <image:tag> && docker image inspect --format '{{index .RepoDigests 0}}' <image:tag>
FROM eclipse-temurin:21-jre-jammy@sha256:f04fb34e053148344e83317976114ec3f37e4b830ec8bdab5a2fe3cecd7d010b

# Architecture specification: doc-sandbox/arquitectura/03-aislamiento.md & 04-ejecutor.md
# Image for java21-checkstyle execution profile (Checkstyle over student code).
# Deliberate differences from java21-junit:
# - Base image uses JRE instead of JDK because Checkstyle only analyzes source code and does not compile it.
# - Downloads Checkstyle 14.1.0 and its specific runtime dependencies instead of JUnit/ArchUnit.
# - Uses slf4j-simple 2.0.18 (Checkstyle's declared dependency) instead of slf4j-nop.
ARG IMAGE_VERSION

LABEL profile="java21-checkstyle"
LABEL version="${IMAGE_VERSION}"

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
# Download checkstyle 14.1.0 and its exact runtime dependencies with strict sha256 verification.
# Checkstyle uses slf4j-simple 2.0.18 explicitly as a runtime dependency.
# Other dependencies are justified by Checkstyle 14.1.0 POM and their transitive requirements:
# - guava 33.7.1-jre (and its deps: failureaccess, listenablefuture, jspecify, error_prone_annotations, j2objc-annotations)
# - commons-beanutils 1.11.0 (and its deps: commons-logging, commons-collections)
# - reflections 0.10.2 (and its deps: javassist, slf4j-api)
# - Saxon-HE 12.9 (and its dep: xmlresolver)
# - antlr4-runtime 4.13.2, picocli 4.7.7
RUN mkdir -p /libs && \
    curl -fsSL -o /libs/checkstyle-14.1.0.jar https://repo1.maven.org/maven2/com/puppycrawl/tools/checkstyle/14.1.0/checkstyle-14.1.0.jar && \
    echo "e8bfa553c63d4c0ddcc56a217ebda99cebc75d27ddacc2b3d4b1a2027dae39b8  /libs/checkstyle-14.1.0.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/error_prone_annotations-2.50.0.jar https://repo1.maven.org/maven2/com/google/errorprone/error_prone_annotations/2.50.0/error_prone_annotations-2.50.0.jar && \
    echo "4667724877f1d37a689202da191e23efa7657c62eef93ccdac406eccfe5cdd0a  /libs/error_prone_annotations-2.50.0.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/failureaccess-1.0.3.jar https://repo1.maven.org/maven2/com/google/guava/failureaccess/1.0.3/failureaccess-1.0.3.jar && \
    echo "cbfc3906b19b8f55dd7cfd6dfe0aa4532e834250d7f080bd8d211a3e246b59cb  /libs/failureaccess-1.0.3.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/guava-33.7.1-jre.jar https://repo1.maven.org/maven2/com/google/guava/guava/33.7.1-jre/guava-33.7.1-jre.jar && \
    echo "796d8e28ac64e83a47c4c5935a8fecc4682650a04bbdead738ef0f5a3a0e6c46  /libs/guava-33.7.1-jre.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/listenablefuture-9999.0-empty-to-avoid-conflict-with-guava.jar https://repo1.maven.org/maven2/com/google/guava/listenablefuture/9999.0-empty-to-avoid-conflict-with-guava/listenablefuture-9999.0-empty-to-avoid-conflict-with-guava.jar && \
    echo "b372a037d4230aa57fbeffdef30fd6123f9c0c2db85d0aced00c91b974f33f99  /libs/listenablefuture-9999.0-empty-to-avoid-conflict-with-guava.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/j2objc-annotations-3.1.jar https://repo1.maven.org/maven2/com/google/j2objc/j2objc-annotations/3.1/j2objc-annotations-3.1.jar && \
    echo "84d3a150518485f8140ea99b8a985656749629f6433c92b80c75b36aba3b099b  /libs/j2objc-annotations-3.1.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/commons-beanutils-1.11.0.jar https://repo1.maven.org/maven2/commons-beanutils/commons-beanutils/1.11.0/commons-beanutils-1.11.0.jar && \
    echo "9e44ba68ec9a3f21286fa2a8bbb003b735c0f69101bb43144b79f4f8aaa74709  /libs/commons-beanutils-1.11.0.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/commons-collections-3.2.2.jar https://repo1.maven.org/maven2/commons-collections/commons-collections/3.2.2/commons-collections-3.2.2.jar && \
    echo "eeeae917917144a68a741d4c0dff66aa5c5c5fd85593ff217bced3fc8ca783b8  /libs/commons-collections-3.2.2.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/commons-logging-1.4.0.jar https://repo1.maven.org/maven2/commons-logging/commons-logging/1.4.0/commons-logging-1.4.0.jar && \
    echo "d175dbd751dd782a63bde28c7a039520e971f25e84b79c19b8435edc3603e0dc  /libs/commons-logging-1.4.0.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/picocli-4.7.7.jar https://repo1.maven.org/maven2/info/picocli/picocli/4.7.7/picocli-4.7.7.jar && \
    echo "f86e30fffd10d2b13b8caa8d4b237a7ee61f2ffccf5b1941de718b765d235bf8  /libs/picocli-4.7.7.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/Saxon-HE-12.9.jar https://repo1.maven.org/maven2/net/sf/saxon/Saxon-HE/12.9/Saxon-HE-12.9.jar && \
    echo "8f3a9216a537367132293eacbba9df062eace8f8b16a184af59e2e4839d4cd41  /libs/Saxon-HE-12.9.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/antlr4-runtime-4.13.2.jar https://repo1.maven.org/maven2/org/antlr/antlr4-runtime/4.13.2/antlr4-runtime-4.13.2.jar && \
    echo "dd3e8a13a2d669bf84fb8d834de35ce4875f27157698d206241ec8488aadcaf7  /libs/antlr4-runtime-4.13.2.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/javassist-3.28.0-GA.jar https://repo1.maven.org/maven2/org/javassist/javassist/3.28.0-GA/javassist-3.28.0-GA.jar && \
    echo "57d0a9e9286f82f4eaa851125186997f811befce0e2060ff0a15a77f5a9dd9a7  /libs/javassist-3.28.0-GA.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/jspecify-1.0.1.jar https://repo1.maven.org/maven2/org/jspecify/jspecify/1.0.1/jspecify-1.0.1.jar && \
    echo "070d75f261fe4c5b8202508366715f7f2d4660f88c8ef7e6d3575e48c9683b66  /libs/jspecify-1.0.1.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/reflections-0.10.2.jar https://repo1.maven.org/maven2/org/reflections/reflections/0.10.2/reflections-0.10.2.jar && \
    echo "938a2d08fe54050d7610b944d8ddc3a09355710d9e6be0aac838dbc04e9a2825  /libs/reflections-0.10.2.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/slf4j-api-2.0.18.jar https://repo1.maven.org/maven2/org/slf4j/slf4j-api/2.0.18/slf4j-api-2.0.18.jar && \
    echo "44508fd1576500688c790b190acdd16fec4f8c79a3e0b900afd70503cf055f55  /libs/slf4j-api-2.0.18.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/slf4j-simple-2.0.18.jar https://repo1.maven.org/maven2/org/slf4j/slf4j-simple/2.0.18/slf4j-simple-2.0.18.jar && \
    echo "8268bd018a5709b07209e0d8ca6221a37584ba1bc12ba985b8335a82c648bdd0  /libs/slf4j-simple-2.0.18.jar" | sha256sum -c - && \
    curl -fsSL -o /libs/xmlresolver-5.3.3.jar https://repo1.maven.org/maven2/org/xmlresolver/xmlresolver/5.3.3/xmlresolver-5.3.3.jar && \
    echo "1fe4d5b92f708dcdb82dbce12919e0171e6b5ca62c6dca6220483625098feb5f  /libs/xmlresolver-5.3.3.jar" | sha256sum -c - && \
    chmod 0444 /libs/*.jar && \
    chown -R root:root /libs && \
    java -cp "/libs/*" com.puppycrawl.tools.checkstyle.Main --version

# Setup /opt/sandbox directory and copy supervisor.sh (Layer 1 isolation entrypoint)
# We copy supervisor.sh from java21-junit directory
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
