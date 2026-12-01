# Ephemeral Jenkins agent for the Sandbox grader (HU-5.7-T3). The grader-agent image is
# distroless (no shell, uid 65532) and cannot be a Jenkins agent by itself, so this image is
# jenkins/inbound-agent (user jenkins, uid 1000, no Docker CLI) plus the grader-agent libraries.
#
# Built on the host (.github/ is frozen). GRADER_AGENT_IMAGE is required and must be pinned by
# digest (repo@sha256:...); for local runs build grader-agent/Dockerfile and use the digest of
# the local image, see odd/tasks/hu-5-7-t3-ephemeral-agents.md:
#   GRADER_AGENT_IMAGE=<ref@sha256:...> docker compose -f .compose/docker-compose.jenkins.yml \
#     --profile build build agent-image
# To update the base digest: docker pull <image:tag> && docker image inspect --format '{{index .RepoDigests 0}}' <image:tag>
ARG GRADER_AGENT_IMAGE
FROM ${GRADER_AGENT_IMAGE} AS agent

FROM jenkins/inbound-agent:3391.va_37fa_a_305d6d-5-jdk21@sha256:64a27e807d216d527a7f5224e6ff9733b5cbd8650db3b5dfd0aea3b94949460f

# A blank or tag-only reference must fail the build, not silently pick a moving image.
ARG GRADER_AGENT_IMAGE
RUN case "${GRADER_AGENT_IMAGE}" in *@sha256:????????????????????????????????????????????????????????????????) ;; \
      *) echo "GRADER_AGENT_IMAGE must be pinned by digest (repo@sha256:...), got '${GRADER_AGENT_IMAGE}'" >&2; exit 1;; esac

ENV LC_ALL=C.UTF-8

# Same directory as grader-agent/Dockerfile.
COPY --from=agent /opt/agent/lib/ /opt/agent/lib/
