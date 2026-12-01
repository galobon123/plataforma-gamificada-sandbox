package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunView;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DryRunRegistry;
import ar.edu.utn.frc.tup.p4.security.RoleAccess;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.lenient;

/**
 * Unit tests for {@link GetDryRunQuery} (Fix #415).
 */
@ExtendWith(MockitoExtension.class)
class GetDryRunQueryTest {

    private static final UUID DRY_RUN_ID = UUID.fromString("225a0e77-d445-47c0-8ef7-7a616e872e53");
    private static final UUID ORGANIZATION_ID = TestOrganizationIds.ORGANIZATION_ID;
    private static final String AUTHOR_TEACHER = "prof-author";
    private static final String OTHER_TEACHER = "prof-other";
    private static final String ADMIN_USER = "admin-user";
    private static final String SHA_256 = "9d5b182a30a394aaaf75dcd0a31165a06235ada274e9eeadeaf4b538bc9ec874";
    private static final Instant CREATED_AT = Instant.parse("2026-10-17T20:50:03Z");

    @Mock
    private DryRunRegistry registry;

    @Mock
    private RoleAccess roleAccess;

    @Mock
    private OrganizationContext organizationContext;

    @Mock
    private Authentication authentication;

    private GetDryRunQuery query;

    @BeforeEach
    void setUp() {
        lenient().when(organizationContext.currentOrganizationId()).thenReturn(ORGANIZATION_ID);
        query = new GetDryRunQuery(registry, roleAccess, organizationContext);
    }

    @Test
    @DisplayName("Allows author teacher to view dry-run")
    void allowsAuthorTeacherToViewDryRun() {
        final DryRunView view = sampleView(AUTHOR_TEACHER);
        when(registry.findById(DRY_RUN_ID, ORGANIZATION_ID)).thenReturn(Optional.of(view));
        when(roleAccess.isAdmin(authentication)).thenReturn(false);
        when(authentication.getName()).thenReturn(AUTHOR_TEACHER);

        final DryRunResponse response = query.byId(DRY_RUN_ID.toString(), authentication);

        assertThat(response).isNotNull();
        assertThat(response.dryRunId()).isEqualTo(DRY_RUN_ID.toString());
    }

    @Test
    @DisplayName("Allows admin to view any dry-run")
    void allowsAdminToViewAnyDryRun() {
        final DryRunView view = sampleView(AUTHOR_TEACHER);
        when(registry.findById(DRY_RUN_ID, ORGANIZATION_ID)).thenReturn(Optional.of(view));
        when(roleAccess.isAdmin(authentication)).thenReturn(true);

        final DryRunResponse response = query.byId(DRY_RUN_ID.toString(), authentication);

        assertThat(response).isNotNull();
        assertThat(response.dryRunId()).isEqualTo(DRY_RUN_ID.toString());
        assertThat(ADMIN_USER).isNotEqualTo(AUTHOR_TEACHER);
    }

    @Test
    @DisplayName("Rejects another teacher with 404 SANDBOX_DRY_RUN_NOT_FOUND")
    void rejectsAnotherTeacherWithNotFound() {
        final DryRunView view = sampleView(AUTHOR_TEACHER);
        when(registry.findById(DRY_RUN_ID, ORGANIZATION_ID)).thenReturn(Optional.of(view));
        when(roleAccess.isAdmin(authentication)).thenReturn(false);
        when(authentication.getName()).thenReturn(OTHER_TEACHER);

        assertThatThrownBy(() -> query.byId(DRY_RUN_ID.toString(), authentication))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    final ApiException apiException = (ApiException) ex;
                    assertThat(apiException.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(apiException.getCode()).isEqualTo(ErrorCode.SANDBOX_DRY_RUN_NOT_FOUND);
                    assertThat(apiException.getParams()).containsEntry("dryRunId", DRY_RUN_ID.toString());
                });
    }

    @Test
    @DisplayName("Rejects null or anonymous authentication with 404 SANDBOX_DRY_RUN_NOT_FOUND")
    void rejectsNullAuthenticationWithNotFound() {
        final DryRunView view = sampleView(AUTHOR_TEACHER);
        when(registry.findById(DRY_RUN_ID, ORGANIZATION_ID)).thenReturn(Optional.of(view));
        when(roleAccess.isAdmin(null)).thenReturn(false);

        assertThatThrownBy(() -> query.byId(DRY_RUN_ID.toString(), null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    final ApiException apiException = (ApiException) ex;
                    assertThat(apiException.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(apiException.getCode()).isEqualTo(ErrorCode.SANDBOX_DRY_RUN_NOT_FOUND);
                });
    }

    @Test
    @DisplayName("Rejects unknown dry run with 404")
    void rejectsUnknownDryRunWithNotFound() {
        when(registry.findById(DRY_RUN_ID, ORGANIZATION_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> query.byId(DRY_RUN_ID.toString(), authentication))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    final ApiException apiException = (ApiException) ex;
                    assertThat(apiException.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(apiException.getCode()).isEqualTo(ErrorCode.SANDBOX_DRY_RUN_NOT_FOUND);
                });
    }

    @Test
    @DisplayName("Rejects malformed uuid with 404")
    void rejectsMalformedUuidWithNotFound() {
        assertThatThrownBy(() -> query.byId("not-a-uuid", authentication))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    final ApiException apiException = (ApiException) ex;
                    assertThat(apiException.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(apiException.getCode()).isEqualTo(ErrorCode.SANDBOX_DRY_RUN_NOT_FOUND);
                    assertThat(apiException.getParams()).containsEntry("dryRunId", "not-a-uuid");
                });
    }

    private static DryRunView sampleView(final String requestedBy) {
        return new DryRunView(DRY_RUN_ID, "PENDING", SHA_256, CREATED_AT, null, requestedBy,
                new DryRunOutcome(null, null, null, List.of()));
    }
}
