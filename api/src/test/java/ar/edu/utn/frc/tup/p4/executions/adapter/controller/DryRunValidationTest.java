package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.adapter.DryRunApplicationService;
import ar.edu.utn.frc.tup.p4.security.RoleAccess;
import ar.edu.utn.frc.tup.p4.shared.errors.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.time.Clock;
import java.time.ZoneOffset;

import static org.hamcrest.Matchers.is;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP validation, contract errors, payload boundaries, and input mapping for {@code POST /executions/dry-run}
 * and {@code GET /executions/dry-run/{dry_run_id}}.
 */
class DryRunValidationTest {

    private static final String DRY_RUN_PATH = "/api/sandbox/executions/dry-run";
    private static final String DRY_RUN_BY_ID_PATH = "/api/sandbox/executions/dry-run/{dry_run_id}";
    private static final String CODE_PATH = "$.code";
    private static final String VALIDATION_ERROR = "VALIDATION_ERROR";
    private static final String BAD_REQUEST = "BAD_REQUEST";
    private static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
    private static final String NOT_FOUND_CODE = "SANDBOX_DRY_RUN_NOT_FOUND";

    private static final String SHA_40 = "a1b2c3d4e5f60718293a4b5c6d7e8f9012345678";
    private static final String VALID_CONFIG = "schemaVersion: 1\nprofile: java21-junit\n";


    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        final DryRunApplicationService applicationService = mock(DryRunApplicationService.class);
        final RoleAccess roleAccess = mock(RoleAccess.class);
        final GetDryRunQuery getDryRunQuery = new GetDryRunQuery(mock(ar.edu.utn.frc.tup.p4.executions.domain.port.DryRunRegistry.class), roleAccess,
                mock(ar.edu.utn.frc.tup.p4.authz.OrganizationContext.class));
        final DryRunController controller = new DryRunController(applicationService, getDryRunQuery);

        final ProblemFactory problemFactory = TestProblems.factory();
        final GlobalExceptionHandler globalHandler = new GlobalExceptionHandler(problemFactory);
        final Clock clock = Clock.fixed(TestProblems.NOW, ZoneOffset.UTC);
        final DryRunExceptionHandler dryRunHandler = new DryRunExceptionHandler(problemFactory, clock);

        final LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        this.mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(dryRunHandler, globalHandler)
                                .addPlaceholderValue("app.api.private-path", "/api/sandbox")
                .setValidator(validator)
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "12345", "null", "undefined"})
    @DisplayName("GET /executions/dry-run/{dry_run_id} with malformed id responds 404 SANDBOX_DRY_RUN_NOT_FOUND, never 500")
    void getWithMalformedIdRespondsNotFound(final String malformedId) throws Exception {
        mockMvc.perform(get(DRY_RUN_BY_ID_PATH, malformedId)
                        .principal(new TestingAuthenticationToken("teacher-1", null, "ROLE_PROFESSOR")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(NOT_FOUND_CODE)))
                .andExpect(jsonPath("$.params.dryRunId", is(malformedId)));
    }

}
