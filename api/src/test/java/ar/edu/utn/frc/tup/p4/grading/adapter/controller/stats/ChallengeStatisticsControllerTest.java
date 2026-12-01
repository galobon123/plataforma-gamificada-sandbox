package ar.edu.utn.frc.tup.p4.grading.adapter.controller.stats;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.grading.domain.stats.ChallengeStatistics;
import ar.edu.utn.frc.tup.p4.grading.domain.stats.FailedTestStatistic;
import ar.edu.utn.frc.tup.p4.grading.usecase.GetChallengeStatistics;
import ar.edu.utn.frc.tup.p4.shared.errors.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.util.List;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChallengeStatisticsControllerTest {

    private static final String ENDPOINT = "/api/sandbox/grading/challenges/statistics";
    private static final String VALID_REPO = "utn-tpi/tests";
    private static final String VALID_PATH = "tp1/grading.yml";

    private GetChallengeStatistics useCase;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        useCase = mock(GetChallengeStatistics.class);
        final OrganizationContext organizationContext = mock(OrganizationContext.class);
        when(organizationContext.currentOrganizationId()).thenReturn(TestOrganizationIds.ORGANIZATION_ID);
        final ChallengeStatisticsController controller = new ChallengeStatisticsController(useCase, organizationContext);
        final ProblemFactory problemFactory = TestProblems.factory();
        final GlobalExceptionHandler exceptionHandler = new GlobalExceptionHandler(problemFactory);

        final LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(exceptionHandler)
                .addPlaceholderValue("app.api.private-path", "/api/sandbox")
                .setValidator(validator)
                .build();
    }

    @Test
    @DisplayName("Average case: returns 200 with full statistics when parameters are valid")
    void averageCaseReturns200WithFullStatistics() throws Exception {
        final ChallengeStatistics domain = new ChallengeStatistics(
                VALID_REPO,
                VALID_PATH,
                30,
                25,
                25,
                20,
                new BigDecimal("0.8000"),
                new BigDecimal("82.50"),
                25,
                1000,
                List.of(
                        new FailedTestStatistic("ar.edu.utn.dijkstra.EdgeCasesTest", "testCiclosNegativos", "bordes", 5),
                        new FailedTestStatistic("ar.edu.utn.dijkstra.BasicTest", "testResta", "basicos", 2)
                )
        );

        when(useCase.execute(eq(VALID_REPO), eq(VALID_PATH), eq(new BigDecimal("70.0")), eq(5),
                eq(TestOrganizationIds.ORGANIZATION_ID)))
                .thenReturn(domain);

        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", VALID_REPO)
                        .param("tests_path", VALID_PATH)
                        .param("pass_threshold", "70.0")
                        .param("max_failed_tests", "5")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.tests_repo", is(VALID_REPO)))
                .andExpect(jsonPath("$.tests_path", is(VALID_PATH)))
                .andExpect(jsonPath("$.total_submissions", is(30)))
                .andExpect(jsonPath("$.completed_submissions", is(25)))
                .andExpect(jsonPath("$.graded_submissions", is(25)))
                .andExpect(jsonPath("$.approved_submissions", is(20)))
                .andExpect(jsonPath("$.approval_rate", is(0.8000)))
                .andExpect(jsonPath("$.average_score", is(82.50)))
                .andExpect(jsonPath("$.results_scanned", is(25)))
                .andExpect(jsonPath("$.results_window", is(1000)))
                .andExpect(jsonPath("$.most_failed_tests", hasSize(2)))
                .andExpect(jsonPath("$.most_failed_tests[0].class_name", is("ar.edu.utn.dijkstra.EdgeCasesTest")))
                .andExpect(jsonPath("$.most_failed_tests[0].method_name", is("testCiclosNegativos")))
                .andExpect(jsonPath("$.most_failed_tests[0].suite", is("bordes")))
                .andExpect(jsonPath("$.most_failed_tests[0].failure_count", is(5)));

        verify(useCase).execute(VALID_REPO, VALID_PATH, new BigDecimal("70.0"), 5,
                TestOrganizationIds.ORGANIZATION_ID);
    }

    @Test
    @DisplayName("Edge case: applies default pass_threshold 60.0 and max_failed_tests 10 when omitted")
    void appliesDefaultParametersWhenOmitted() throws Exception {
        final ChallengeStatistics domain = new ChallengeStatistics(
                VALID_REPO,
                VALID_PATH,
                10,
                10,
                10,
                6,
                new BigDecimal("0.6000"),
                new BigDecimal("70.00"),
                10,
                1000,
                List.of()
        );

        when(useCase.execute(eq(VALID_REPO), eq(VALID_PATH), eq(new BigDecimal("60.0")), eq(10),
                eq(TestOrganizationIds.ORGANIZATION_ID)))
                .thenReturn(domain);

        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", VALID_REPO)
                        .param("tests_path", VALID_PATH)
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_submissions", is(10)))
                .andExpect(jsonPath("$.approved_submissions", is(6)))
                .andExpect(jsonPath("$.most_failed_tests", hasSize(0)));

        verify(useCase).execute(VALID_REPO, VALID_PATH, new BigDecimal("60.0"), 10,
                TestOrganizationIds.ORGANIZATION_ID);
    }

    @Test
    @DisplayName("Edge case: 0 submissions returns 200 with null rates/averages and empty failed tests list")
    void zeroSubmissionsReturns200WithNullMetrics() throws Exception {
        final ChallengeStatistics domain = new ChallengeStatistics(
                VALID_REPO,
                VALID_PATH,
                0,
                0,
                0,
                0,
                null,
                null,
                0,
                1000,
                List.of()
        );

        when(useCase.execute(eq(VALID_REPO), eq(VALID_PATH), any(), any(),
                eq(TestOrganizationIds.ORGANIZATION_ID)))
                .thenReturn(domain);

        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", VALID_REPO)
                        .param("tests_path", VALID_PATH)
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_submissions", is(0)))
                .andExpect(jsonPath("$.approved_submissions", is(0)))
                .andExpect(jsonPath("$.approval_rate", nullValue()))
                .andExpect(jsonPath("$.average_score", nullValue()))
                .andExpect(jsonPath("$.most_failed_tests", hasSize(0)));
    }

    @Test
    @DisplayName("Error case: missing tests_repo returns 400 Bad Request")
    void missingTestsRepoReturns400() throws Exception {
        mockMvc.perform(get(ENDPOINT)
                        .param("tests_path", VALID_PATH))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Error case: missing tests_path returns 400 Bad Request")
    void missingTestsPathReturns400() throws Exception {
        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", VALID_REPO))
                .andExpect(status().isBadRequest());
    }
}
