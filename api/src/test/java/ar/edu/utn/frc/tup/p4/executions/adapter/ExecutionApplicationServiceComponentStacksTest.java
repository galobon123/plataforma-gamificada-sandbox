package ar.edu.utn.frc.tup.p4.executions.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.authz.ActiveOrganizationGuard;
import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.ComponentStackRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.SourceRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest.TestsRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionRejectionMapper;
import ar.edu.utn.frc.tup.p4.executions.domain.AcceptedJobExtras;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobRegistry;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

/**
 * Admission of {@code component_stacks}: an unknown stack id is refused at accept time, before anything is stored,
 * and a request that declares none is accepted exactly as before.
 */
class ExecutionApplicationServiceComponentStacksTest {

    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

    private ExecutionRepository executions;

    private GradingJobRegistry registry;

    private ExecutionApplicationService service;

    @BeforeEach
    void setUp() {
        executions = mock(ExecutionRepository.class);
        registry = mock(GradingJobRegistry.class);
        final OrganizationContext context = mock(OrganizationContext.class);
        when(context.currentOrganizationId()).thenReturn(TestOrganizationIds.ORGANIZATION_ID);
        when(context.currentIdentity()).thenReturn(mock(AuthzIdentity.class));
        service = new ExecutionApplicationService(executions, registry, mock(SourceAdmissionGuard.class),
                new ExecutionRejectionMapper(), context, stackId -> !"rails".equals(stackId), mock(ActiveOrganizationGuard.class));
    }

    private static CreateExecutionRequest request(final List<ComponentStackRequest> stacks) {
        return new CreateExecutionRequest("dotnet10-mstest", "s1", "c1", "a1", new SourceRequest("org/src", SHA),
                new TestsRequest("org/tests", SHA, "ex/one"), null, null, null, stacks);
    }

    @Test
    @DisplayName("a stack id outside the contract is refused with 400 VALIDATION_ERROR before anything is stored")
    void unknownStackIsRefusedBeforeStoring() {
        final CreateExecutionRequest request = request(List.of(new ComponentStackRequest("api", "rails")));

        assertThatThrownBy(() -> service.acceptSource(request, "key"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(ex.getMessage()).contains("rails");
                });
        verifyNoInteractions(executions, registry);
    }

    @Test
    @DisplayName("known stacks are stored with the job at accept time")
    void knownStacksAreStoredWithTheJob() {
        when(executions.findByIdempotencyKey(any(), any())).thenReturn(Optional.empty());
        when(executions.saveIfAbsent(any(Execution.class))).thenReturn(true);

        service.acceptSource(request(List.of(new ComponentStackRequest("api", "aspnet-core"))), "key");

        final ArgumentCaptor<AcceptedJobExtras> extras = ArgumentCaptor.forClass(AcceptedJobExtras.class);
        verify(registry).insertPendingJob(any(UUID.class), eq("a1"), eq("dotnet10-mstest"), any(), extras.capture(),
                eq(TestOrganizationIds.ORGANIZATION_ID));
        assertThat(extras.getValue().componentStacks()).isEqualTo(Map.of("api", "aspnet-core"));
        verify(registry, never()).insertPendingJob(any(), any(), any(), any(), any(UUID.class));
    }

    /** The fingerprint the service stored for a request. */
    private String fingerprintOf(final CreateExecutionRequest request) {
        when(executions.findByIdempotencyKey(any(), any())).thenReturn(Optional.empty());
        when(executions.saveIfAbsent(any(Execution.class))).thenReturn(true);
        service.acceptSource(request, "key");
        final ArgumentCaptor<Execution> saved = ArgumentCaptor.forClass(Execution.class);
        verify(executions, atLeastOnce()).saveIfAbsent(saved.capture());
        return saved.getValue().getBundleFingerprint();
    }

    @Test
    @DisplayName("without component_stacks the fingerprint is byte for byte the legacy one, empty list included")
    void fingerprintWithoutStacksIsTheLegacyOne() throws Exception {
        final StringBuilder raw = new StringBuilder();
        for (final String field : new String[] {"dotnet10-mstest", "s1", "c1", "a1", "org/src", SHA, "org/tests", SHA,
            "ex/one"}) {
            raw.append(field.length()).append(':').append(field);
        }
        final String legacy = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(raw.toString().getBytes(StandardCharsets.UTF_8)));

        assertThat(fingerprintOf(request(null))).isEqualTo(legacy);
        assertThat(fingerprintOf(request(List.of()))).isEqualTo(legacy);
    }

    @Test
    @DisplayName("with component_stacks the fingerprint changes, and ignores the order of the entries")
    void fingerprintWithStacksDiffersAndIsOrderIndependent() {
        final ComponentStackRequest api = new ComponentStackRequest("api", "aspnet-core");
        final ComponentStackRequest web = new ComponentStackRequest("web-ui", "java-console");

        final String plain = fingerprintOf(request(null));
        final String ab = fingerprintOf(request(List.of(api, web)));
        final String ba = fingerprintOf(request(List.of(web, api)));
        final String other = fingerprintOf(request(List.of(new ComponentStackRequest("api", "spring-boot"), web)));

        assertThat(ab).isNotEqualTo(plain).isEqualTo(ba).isNotEqualTo(other);
    }


    @Test
@DisplayName("a request without component_stacks is accepted as before, empty list included")
    void requestWithoutStacksIsAcceptedAsBefore() {
        when(executions.findByIdempotencyKey(any(), any())).thenReturn(Optional.empty());
        when(executions.saveIfAbsent(any(Execution.class))).thenReturn(true);

        assertThat(service.acceptSource(request(null), "k1").executionId()).isNotNull();
        assertThat(service.acceptSource(request(List.of()), "k2").executionId()).isNotNull();
    }
}
