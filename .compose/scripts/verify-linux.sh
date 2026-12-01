#!/usr/bin/env bash
# Corre `verify` de runner y grader-agent en un contenedor Linux (issue #556), donde los tests
# que dependen de `setsid`, mkfifo o POSIX no se saltan. Requiere Docker.
#   .compose/scripts/verify-linux.sh [args extra de Maven]
# Con el test del contenedor real (necesita un daemon con cgroup v2 y la imagen del runner):
#   .compose/scripts/verify-linux.sh -Dsandbox.docker.it=true -Dgrader.it.runner.image=grader-agent-it-runner
# Ese caso monta el socket del daemon del host y comparte /tmp/grader-it con el daemon: el test crea
# directorios temporales que luego se montan en el contenedor del runner, y el daemon los resuelve
# en SU sistema de archivos, asi que la ruta tiene que ser la misma dentro y fuera. Construi antes la
# imagen como indica RunnerContainerIntegrationTest.
# Variables opcionales: MAVEN_IMAGE (default maven:3.9.16-eclipse-temurin-21-noble), DOCKER_ARGS
# (por ejemplo "-m 4g --cpus=4 -v m2-tpi:/root/.m2" para limitar recursos o cachear ~/.m2).
# -Dsurefire.useManifestOnlyJar=false: SuiteRunner lanza una JVM hija con java.class.path; con el
# JAR de manifiesto de surefire (el default) esa JVM no encuentra el launcher de JUnit y fallan los
# tests de RunnerMainTest (8 de 38 en el contenedor, tambien tras #561).
# Nota: el contenedor corre como root, asi que en un host Linux los target/ quedan de root
# (limpialos con `sudo ./mvnw clean` o `docker run ... ./mvnw clean`).
set -euo pipefail

repo="$(cd "$(dirname "$0")/../.." && pwd)"
image="${MAVEN_IMAGE:-maven:3.9.16-eclipse-temurin-21-noble}"

docker_args=()
maven_args=(-Dsurefire.useManifestOnlyJar=false)
case " $* " in
  *" -Dsandbox.docker.it=true "*)
    docker_args+=(-v /var/run/docker.sock:/var/run/docker.sock -v /tmp/grader-it:/tmp/grader-it)
    maven_args+=(-DargLine=-Djava.io.tmpdir=/tmp/grader-it) ;;
esac

# MSYS_NO_PATHCONV evita que Git Bash en Windows reescriba /w y el socket.
# shellcheck disable=SC2086  # DOCKER_ARGS se separa por palabras a proposito
MSYS_NO_PATHCONV=1 docker run --rm ${DOCKER_ARGS:-} ${docker_args[@]+"${docker_args[@]}"} -v "$repo":/w -w /w "$image" \
  ./mvnw -B -pl runner,grader-agent -am verify "${maven_args[@]}" "$@"
"$repo/.compose/scripts/skipped-tests.sh"
