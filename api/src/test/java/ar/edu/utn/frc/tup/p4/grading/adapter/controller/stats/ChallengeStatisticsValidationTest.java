package ar.edu.utn.frc.tup.p4.grading.adapter.controller.stats;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.grading.domain.stats.ChallengeStatistics;
import ar.edu.utn.frc.tup.p4.grading.domain.stats.FailedTestStatistic;
import ar.edu.utn.frc.tup.p4.grading.usecase.GetChallengeStatistics;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import ar.edu.utn.frc.tup.p4.shared.errors.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.math.BigDecimal;
import java.util.List;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Parameter validation and boundary values
 * for {@link ChallengeStatisticsController} ({@code GET /grading/challenges/statistics}).
 */
class ChallengeStatisticsValidationTest {

    private static final String ENDPOINT = "/api/sandbox/grading/challenges/statistics";
    private static final String VALID_REPO = "utn-tpi/tests";
    private static final String VALID_PATH = "tp1/grading.yml";
    private static final String CODE_PATH = "$.code";
    private static final String VALIDATION_ERROR = "VALIDATION_ERROR";

    private GetChallengeStatistics useCase;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        useCase = mock(GetChallengeStatistics.class);
        final ChallengeStatisticsController controller = new ChallengeStatisticsController(useCase, mock(OrganizationContext.class));
        final ProblemFactory problemFactory = TestProblems.factory();
        final GlobalExceptionHandler exceptionHandler = new GlobalExceptionHandler(problemFactory);

        final LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        this.mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(exceptionHandler)
                .addPlaceholderValue("app.api.private-path", "/api/sandbox")
                .setValidator(validator)
                .build();
    }

    private ChallengeStatistics dummyStats() {
        return new ChallengeStatistics(
                VALID_REPO, VALID_PATH, 10, 8, 8, 6,
                new BigDecimal("0.7500"), new BigDecimal("75.00"),
                8, 1000,
                List.of(new FailedTestStatistic("com.Test", "test1", "s1", 2)));
    }

    @Test
    @DisplayName("GET /grading/challenges/statistics rejects tests_repo exceeding max length")
    void getRejectsOversizedTestsRepo() throws Exception {
        final String longOwner = "a".repeat(150);
        final String longRepo = "b".repeat(TestsScope.REPO_MAX_LENGTH);
        final String repo = longOwner + "/" + longRepo;

        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", repo)
                        .param("tests_path", VALID_PATH))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));

        verify(useCase, never()).execute(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("GET /grading/challenges/statistics rejects tests_path exceeding max length")
    void getRejectsOversizedTestsPath() throws Exception {
        final String oversizedPath = "a/".repeat(251) + "grading.yml"; // > 500 chars

        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", VALID_REPO)
                        .param("tests_path", oversizedPath))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));

        verify(useCase, never()).execute(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-0.1", "100.1", "not-a-number"})
    @DisplayName("GET /grading/challenges/statistics rejects pass_threshold outside [0.0, 100.0] or non-numeric")
    void getRejectsInvalidPassThresholdBoundaries(final String threshold) throws Exception {
        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", VALID_REPO)
                        .param("tests_path", VALID_PATH)
                        .param("pass_threshold", threshold))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));

        verify(useCase, never()).execute(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.0", "100.0"})
    @DisplayName("GET /grading/challenges/statistics accepts valid pass_threshold boundaries")
    void getAcceptsValidPassThresholdBoundaries(final String threshold) throws Exception {
        when(useCase.execute(eq(VALID_REPO), eq(VALID_PATH), eq(new BigDecimal(threshold)), any(), any()))
                .thenReturn(dummyStats());

        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", VALID_REPO)
                        .param("tests_path", VALID_PATH)
                        .param("pass_threshold", threshold))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "not-an-integer"})
    @DisplayName("GET /grading/challenges/statistics rejects max_failed_tests outside [1, 100] or non-integer")
    void getRejectsInvalidMaxFailedTestsBoundaries(final String limit) throws Exception {
        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", VALID_REPO)
                        .param("tests_path", VALID_PATH)
                        .param("max_failed_tests", limit))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));

        verify(useCase, never()).execute(any(), any(), any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "100"})
    @DisplayName("GET /grading/challenges/statistics accepts valid max_failed_tests boundaries")
    void getAcceptsValidMaxFailedTestsBoundaries(final String limit) throws Exception {
        when(useCase.execute(eq(VALID_REPO), eq(VALID_PATH), any(), eq(Integer.valueOf(limit)), any()))
                .thenReturn(dummyStats());

        mockMvc.perform(get(ENDPOINT)
                        .param("tests_repo", VALID_REPO)
                        .param("tests_path", VALID_PATH)
                        .param("max_failed_tests", limit))
                .andExpect(status().isOk());
    }
}
