package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.grading.adapter.ReceiveGradingResult;
import ar.edu.utn.frc.tup.p4.grading.domain.ResultEnvelope;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.AgentCapabilities;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.GradingJobNotFoundException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingMaterialSource;
import ar.edu.utn.frc.tup.p4.grading.usecase.ClaimGradingJob;
import ar.edu.utn.frc.tup.p4.security.agent.AgentIdentity;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Optional;

/**
 * The four routes the grading agent calls from CI (HU-3.1-T2): claim and read
 * the manifest, download the two tarballs and deliver the result. The caller
 * is the {@link AgentIdentity} the agent filter put in the SecurityContext;
 * failures are mapped by {@link GradingAgentExceptionHandler}.
 */
@Hidden
@RestController
@RequestMapping("${app.api.public-path}/grading-jobs/{id:\\d+}")
public class GradingAgentController {

    /** Media type of the tarballs. */
    private static final MediaType X_TAR = MediaType.parseMediaType("application/x-tar");

    /** Claims the job and builds its manifest. */
    private final ClaimGradingJob claimGradingJob;

    /** Reads the stored tarballs. */
    private final GradingMaterialSource materialSource;

    /** Scores and accepts the delivered result. */
    private final ReceiveGradingResult receiveGradingResult;

    /** Reads the result body under the transport rules. */
    private final ResultBodyReader resultBodyReader;

    /**
     * @param claim claims the job and builds its manifest
     * @param material reads the stored tarballs
     * @param receive scores and accepts the delivered result
     * @param reader reads the result body under the cap
     */
    public GradingAgentController(final ClaimGradingJob claim, final GradingMaterialSource material,
                                  final ReceiveGradingResult receive, final ResultBodyReader reader) {
        this.claimGradingJob = claim;
        this.materialSource = material;
        this.receiveGradingResult = receive;
        this.resultBodyReader = reader;
    }

    /**
     * Claims the job for the calling run and returns its manifest; a repeat
     * from the same run returns the same manifest.
     *
     * @param id the grading job id
     * @param identity the calling run
     * @param capabilities the agent's capability announcement, absent for a version 1 agent
     * @return the manifest, schema version 1 or, for an agent that announced it, 2
     */
    @GetMapping("/manifest")
    public GradingManifestResponse manifest(@PathVariable("id") final long id,
                                            @AuthenticationPrincipal final AgentIdentity identity,
                                            @RequestHeader(value = AgentCapabilities.HEADER, required = false)
                                            final String capabilities) {
        return GradingManifestResponse.from(claimGradingJob.claim(id, identity.runId(), identity.runAttempt(),
                identity.tokenId(), AgentCapabilities.manifestVersions(capabilities)));
    }

    /**
     * Served only while the job is RUNNING and only to the claiming run; any
     * other case is a 404 that does not reveal whether the job exists.
     *
     * @param id the grading job id
     * @param identity the calling run
     * @return the stored source tarball
     */
    @GetMapping("/source.tar")
    public ResponseEntity<byte[]> source(@PathVariable("id") final long id,
                                         @AuthenticationPrincipal final AgentIdentity identity) {
        return tarball(id, materialSource.source(id, identity.runId()));
    }

    /**
     * Same access rule as {@link #source}.
     *
     * @param id the grading job id
     * @param identity the calling run
     * @return the stored tests tarball
     */
    @GetMapping("/tests.tar")
    public ResponseEntity<byte[]> tests(@PathVariable("id") final long id,
                                        @AuthenticationPrincipal final AgentIdentity identity) {
        return tarball(id, materialSource.tests(id, identity.runId()));
    }

    /**
     * Delivers the agent result: transport checks first, then the envelope,
     * then the use case. No outer transaction on purpose: the use case relies
     * on catching the exception of its own transactional step.
     *
     * @param id the grading job id
     * @param identity the calling run
     * @param request the request; its body is read manually under the cap
     * @return 204 No Content
     * @throws java.io.IOException never in practice; the body stream failed to open
     */
    @PostMapping("/result")
    public ResponseEntity<Void> result(@PathVariable("id") final long id,
                                       @AuthenticationPrincipal final AgentIdentity identity,
                                       final HttpServletRequest request) throws IOException {
        final byte[] body = resultBodyReader.read(request.getContentLengthLong(), request.getInputStream());
        final ResultEnvelope envelope = ResultEnvelopeReader.parse(id, body);
        receiveGradingResult.receive(id, identity.runId(), envelope.json());
        return ResponseEntity.noContent().build();
    }

    // The content type is set on the entity, not through produces: an agent
    // sending Accept: application/json would otherwise get a 406.
    private ResponseEntity<byte[]> tarball(final long id, final Optional<byte[]> bytes) {
        return ResponseEntity.ok()
                .contentType(X_TAR)
                .body(bytes.orElseThrow(() -> new GradingJobNotFoundException(id)));
    }
}
