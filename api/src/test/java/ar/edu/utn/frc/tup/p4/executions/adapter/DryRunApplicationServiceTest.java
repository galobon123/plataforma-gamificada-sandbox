package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.SourceRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.TestsRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.DryRunAcceptedResponse;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.DryRunRequest;
import ar.edu.utn.frc.tup.p4.executions.domain.DraftConfigCheck;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunDraft;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitDecision;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitPolicy;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitRejectedException;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunRejectionCode;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DraftConfigChecker;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DryRunRegistry;
import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.authz.ActiveOrganizationGuard;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.authz.ResourceNotFoundException;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link DryRunApplicationService} (HU-9.2-T3).
 */
@ExtendWith(MockitoExtension.class)
class DryRunApplicationServiceTest {

    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    private static final String CONFIG = "schemaVersion: 1";

    private static final String TEACHER = "prof-1";

    @Mock
    private DraftConfigChecker checker;

    @Mock
    private DryRunRegistry registry;

    @Mock
    private DryRunLimitPolicy limitPolicy;

    @Mock
    private OrganizationContext organizationContext;

    @Mock
    private ActiveOrganizationGuard activeOrganizationGuard;

    private DryRunApplicationService service;

    @BeforeEach
    void setUp() {
        lenient().when(limitPolicy.evaluate(any(), any(UUID.class))).thenReturn(DryRunLimitDecision.allow());
        lenient().when(organizationContext.currentOrganizationId()).thenReturn(TestOrganizationIds.ORGANIZATION_ID);
        service = new DryRunApplicationService(checker, registry, limitPolicy, organizationContext,
                activeOrganizationGuard);
    }

    private static DryRunRequest request(final String config) {
        return new DryRunRequest(config,
                new SourceRequest("docente/solucion", SHA),
                new TestsRequest("docente/tests", SHA, "ej4/grading.yml"));
    }

    private DryRunDraft insertedDraft() {
        final ArgumentCaptor<DryRunDraft> captor = ArgumentCaptor.forClass(DryRunDraft.class);
        verify(registry).insertPending(captor.capture());
        return captor.getValue();
    }

    @Test
    void anInactiveOrganizationIsRefusedBeforeAnythingIsQueued() {
        when(checker.check(CONFIG)).thenReturn(DraftConfigCheck.ok("java21-junit"));
        doThrow(new ResourceNotFoundException()).when(activeOrganizationGuard)
                .requireActive(TestOrganizationIds.ORGANIZATION_ID);

        assertThatThrownBy(() -> service.accept(request(CONFIG), TEACHER))
                .isInstanceOf(ResourceNotFoundException.class);

        verifyNoInteractions(registry, limitPolicy);
    }

    @Test
    void insertsAPendingJobWithTheValuesOfTheRequest() {
        when(checker.check(CONFIG)).thenReturn(DraftConfigCheck.ok("java21-junit"));

        service.accept(request(CONFIG), TEACHER);

        final DryRunDraft draft = insertedDraft();
        assertThat(draft.draftConfig()).isEqualTo(CONFIG);
        assertThat(draft.inputs().source().repo()).isEqualTo("docente/solucion");
        assertThat(draft.inputs().source().sha()).isEqualTo(SHA);
        assertThat(draft.inputs().tests().repo()).isEqualTo("docente/tests");
        assertThat(draft.inputs().tests().sha()).isEqualTo(SHA);
        assertThat(draft.inputs().testsPath()).isEqualTo("ej4/grading.yml");
    }

    @Test
    void usesTheProfileOfTheValidatedConfig() {
        when(checker.check(CONFIG)).thenReturn(DraftConfigCheck.ok("python3-pytest"));

        service.accept(request(CONFIG), TEACHER);

        assertThat(insertedDraft().profileId()).isEqualTo("python3-pytest");
    }

    @Test
    void computesTheSha256OfTheExactConfigBytes() {
        when(checker.check("abc")).thenReturn(DraftConfigCheck.ok("java21-junit"));

        final DryRunAcceptedResponse response = service.accept(request("abc"), TEACHER);

        final String expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        assertThat(response.configSha256()).isEqualTo(expected);
        assertThat(insertedDraft().configSha256()).isEqualTo(expected);
    }

    @Test
    void rejectsAConfigOverTheByteCap() {
        // 3-byte characters: under 262144 characters, over 262144 bytes.
        final String config = "€".repeat(100_000);
        assertThat(config.length()).isLessThan(DryRunRequest.MAX_CONFIG_CHARS);

        assertThatThrownBy(() -> service.accept(request(config), TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(ex.getParams()).containsEntry("field", "grading_config")
                            .containsEntry("max_bytes", 262144);
                });
        verifyNoInteractions(checker, registry);
    }

    @Test
    void rejectsAnInvalidConfigWithoutTouchingTheRegistry() {
        when(checker.check(CONFIG)).thenReturn(DraftConfigCheck.invalid("suites", "basicos", "points sum"));

        assertThatThrownBy(() -> service.accept(request(CONFIG), TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_INVALID_GRADING_CONFIG);
                    assertThat(ex.getMessage()).isEqualTo("points sum");
                });
        verify(registry, never()).insertPending(any());
    }

    @Test
    void mapsAProfileErrorToUnsupportedLanguage() {
        when(checker.check(anyString()))
                .thenReturn(DraftConfigCheck.unsupportedProfile("profile", null, "unsupported profile"));

        assertThatThrownBy(() -> service.accept(request(CONFIG), TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_UNSUPPORTED_LANGUAGE);
                });
        verify(registry, never()).insertPending(any());
    }

    @Test
    void aMissingProfileKeyIsAnInvalidConfigNotAnUnsupportedLanguage() {
        when(checker.check(CONFIG))
                .thenReturn(DraftConfigCheck.invalid("profile", null, "el field 'profile' is required"));

        assertThatThrownBy(() -> service.accept(request(CONFIG), TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getCode()).isEqualTo(ErrorCode.SANDBOX_INVALID_GRADING_CONFIG));
    }

    @Test
    void carriesTheFieldAndTheSuiteOfTheRejectionAsParams() {
        when(checker.check(CONFIG)).thenReturn(DraftConfigCheck.invalid("points", "basicos", "points sum"));

        assertThatThrownBy(() -> service.accept(request(CONFIG), TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getParams()).containsEntry("field", "points")
                                .containsEntry("suite_id", "basicos").hasSize(2));
    }

    @Test
    void omitsTheParamsTheRejectionDoesNotHave() {
        when(checker.check(CONFIG)).thenReturn(DraftConfigCheck.invalid(null, null, "mal formado"));

        assertThatThrownBy(() -> service.accept(request(CONFIG), TEACHER))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.getParams()).isEmpty());
    }

    @Test
    void rejectsARequesterLongerThanTheColumn() {
        final String requester = "u".repeat(DryRunDraft.MAX_REQUESTED_BY_LENGTH + 1);

        assertThatThrownBy(() -> service.accept(request(CONFIG), requester))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(ex.getParams()).containsEntry("field", "requested_by")
                            .containsEntry("max_length", 100);
                });
        verifyNoInteractions(checker, registry);
    }

    @Test
    void acceptsARequesterOfExactlyTheColumnLength() {
        final String requester = "u".repeat(DryRunDraft.MAX_REQUESTED_BY_LENGTH);
        when(checker.check(CONFIG)).thenReturn(DraftConfigCheck.ok("java21-junit"));

        service.accept(request(CONFIG), requester);

        assertThat(insertedDraft().requestedBy()).isEqualTo(requester);
    }

    @Test
    void passesTheRequesterToTheRegistry() {
        when(checker.check(CONFIG)).thenReturn(DraftConfigCheck.ok("java21-junit"));

        service.accept(request(CONFIG), TEACHER);

        assertThat(insertedDraft().requestedBy()).isEqualTo(TEACHER);
    }

    @Test
    void respondsQueuedWithTheDryRunId() {
        when(checker.check(CONFIG)).thenReturn(DraftConfigCheck.ok("java21-junit"));

        final DryRunAcceptedResponse response = service.accept(request(CONFIG), TEACHER);

        assertThat(response.status()).isEqualTo("QUEUED");
        assertThat(response.dryRunId()).isEqualTo(insertedDraft().dryRunId().toString());
    }

    @Test
    void rejectsAtTheLimitWithoutInserting() {
        final Instant retryAfter = Instant.parse("2026-10-17T13:00:00Z");
        when(checker.check(CONFIG)).thenReturn(DraftConfigCheck.ok("java21-junit"));
        when(limitPolicy.evaluate(any(), any(UUID.class))).thenReturn(DryRunLimitDecision.rateLimited(retryAfter));

        assertThatThrownBy(() -> service.accept(request(CONFIG), TEACHER))
                .isInstanceOfSatisfying(DryRunLimitRejectedException.class, ex -> {
                    assertThat(ex.getRejectionCode()).isEqualTo(DryRunRejectionCode.DRY_RUN_RATE_LIMITED);
                    assertThat(ex.getRetryAfter()).isEqualTo(retryAfter);
                });
        verify(registry, never()).insertPending(any());
    }
}
