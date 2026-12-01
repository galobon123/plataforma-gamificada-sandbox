package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.authz.OrganizationRequestFilter;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.ChallengeTargetAssignmentRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.PipelineTargetEntity;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.PipelineTargetJpaRepository;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeTargetAssignments;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import ar.edu.utn.frc.tup.p4.testbuilder.GradingInputsTestBuilder;
import ar.edu.utn.frc.tup.p4.testbuilder.GradingJobEntityTestBuilder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests for {@link TargetAssignmentController} (HU-10.3-T2).
 */
@SpringBootTest(properties = "authz.mode=off")
@ActiveProfiles("test")
class TargetAssignmentControllerTest {

    private static final String ENDPOINT = "/api/sandbox/grading/targets/assignment";
    private static final String PARAM_TESTS_REPO = "tests_repo";
    private static final String PARAM_TESTS_PATH = "tests_path";
    private static final String VALID_REPO = "utn-tpi/tests";
    private static final String VALID_PATH = "tp1/grading.yml";
    private static final String VALIDATION_ERROR_CODE = "VALIDATION_ERROR";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private OrganizationRequestFilter organizationModeRequestFilter;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PipelineTargetJpaRepository targetRepository;

    @Autowired
    private ChallengeTargetAssignmentRepository assignmentRepository;

    @Autowired
    private ChallengeTargetAssignments assignments;

    @Autowired
    private GradingJobRepository gradingJobRepository;

    private MockMvc mockMvc;
    private PipelineTargetEntity defaultTarget;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(organizationModeRequestFilter)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
        assignmentRepository.deleteAll();
        gradingJobRepository.deleteAll();
        targetRepository.deleteAll();

        defaultTarget = targetRepository.saveAndFlush(new PipelineTargetEntity(
                null,
                "Default GitHub Actions",
                "GITHUB_ACTIONS",
                "utn-tpi/grading-runner",
                "grade.yml",
                "main",
                null,
                "env:GITHUB_ACTIONS_DEFAULT",
                null,
                null,
                true,
                true,
                null,
                Instant.now(),
                null));
    }

    @AfterEach
    void tearDown() {
        assignmentRepository.deleteAll();
        gradingJobRepository.deleteAll();
        targetRepository.deleteAll();
    }

    @Test
    void teacherReceives200WithExactSnakeCaseKeysAndNoConfidentialFields() throws Exception {
        final MvcResult mvcResult = mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param(PARAM_TESTS_REPO, VALID_REPO)
                                .param(PARAM_TESTS_PATH, VALID_PATH)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.tests_repo", is(VALID_REPO)))
                .andExpect(jsonPath("$.tests_path", is(VALID_PATH)))
                .andExpect(jsonPath("$.available_targets", hasSize(1)))
                .andExpect(jsonPath("$.available_targets[0].id", is(defaultTarget.getId().intValue())))
                .andExpect(jsonPath("$.available_targets[0].name", is("Default GitHub Actions")))
                .andExpect(jsonPath("$.available_targets[0].kind", is("GITHUB_ACTIONS")))
                .andExpect(jsonPath("$.available_targets[0].is_default", is(true)))
                .andExpect(jsonPath("$.available_targets[0].active", is(true)))
                .andExpect(jsonPath("$.assigned_target_id").value(nullValue()))
                .andExpect(jsonPath("$.effective_target_id", is(defaultTarget.getId().intValue())))
                .andExpect(jsonPath("$.locked", is(false)))
                .andExpect(jsonPath("$.lock_reason").value(nullValue()))
                .andReturn();

        final JsonNode root = objectMapper.readTree(mvcResult.getResponse().getContentAsString());
        final List<String> rootKeys = new ArrayList<>();
        root.fieldNames().forEachRemaining(rootKeys::add);
        assertThat(rootKeys).containsExactlyInAnyOrder(
                "tests_repo",
                "tests_path",
                "available_targets",
                "assigned_target_id",
                "effective_target_id",
                "locked",
                "lock_reason");

        final JsonNode firstTarget = root.get("available_targets").get(0);
        final List<String> targetKeys = new ArrayList<>();
        firstTarget.fieldNames().forEachRemaining(targetKeys::add);
        assertThat(targetKeys)
                .containsExactlyInAnyOrder("id", "name", "kind", "is_default", "active")
                .doesNotContain("repo", "workflow", "base_url", "credential_ref");
    }

    @Test
    void teacherWithoutOrganizationHeaderGetsOrganizationRequired() throws Exception {
        assignments.upsert(VALID_REPO, VALID_PATH, defaultTarget.getId(), TestTeacherIdentity.USER_ID,
                TestOrganizationIds.ORGANIZATION_ID);

        mockMvc.perform(get(ENDPOINT)
                        .param(PARAM_TESTS_REPO, VALID_REPO)
                        .param(PARAM_TESTS_PATH, VALID_PATH)
                        .header("X-Principal-Type", "user")
                        .header("X-User-Id", TestTeacherIdentity.USER_ID)
                        .header("X-User-Roles", "PROFESSOR"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("https://tpi.utn.frc/errors/organization-required"));
    }

    @Test
    void adminReceives200WithAssignedInactiveTargetAndLockedReasonOnRealSubmission()
            throws Exception {
        final PipelineTargetEntity inactiveAssigned = targetRepository.saveAndFlush(
                new PipelineTargetEntity(
                        null,
                        "Legacy Jenkins",
                        "JENKINS",
                        "utn-tpi/jenkins-runner",
                        "grading/Jenkinsfile",
                        "main",
                        "https://jenkins.internal/job/grade",
                        "env:JENKINS_LEGACY",
                        null,
                        null,
                        false,
                        false,
                        null,
                        Instant.now(),
                        null));
        assignments.upsert(VALID_REPO, VALID_PATH, inactiveAssigned.getId(), "admin-1", TestOrganizationIds.ORGANIZATION_ID);
        gradingJobRepository.saveAndFlush(GradingJobEntityTestBuilder.aGradingJobEntity()
                .withJobId(null)
                .withExecutionId(UUID.randomUUID())
                .withInputs(GradingInputsTestBuilder.aGradingInputs()
                        .withTestsRepo(VALID_REPO)
                        .withTestsPath(VALID_PATH)
                        .build())
                .withDryRun(false)
                .build());

        mockMvc.perform(TestTeacherIdentity.withUserRoles(
                        get(ENDPOINT)
                                .param(PARAM_TESTS_REPO, VALID_REPO)
                                .param(PARAM_TESTS_PATH, VALID_PATH),
                        "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available_targets", hasSize(2)))
                .andExpect(jsonPath("$.available_targets[0].id",
                        is(defaultTarget.getId().intValue())))
                .andExpect(jsonPath("$.available_targets[1].id",
                        is(inactiveAssigned.getId().intValue())))
                .andExpect(jsonPath("$.available_targets[1].active", is(false)))
                .andExpect(jsonPath("$.assigned_target_id",
                        is(inactiveAssigned.getId().intValue())))
                .andExpect(jsonPath("$.effective_target_id",
                        is(inactiveAssigned.getId().intValue())))
                .andExpect(jsonPath("$.locked", is(true)))
                .andExpect(jsonPath("$.lock_reason", is("EXISTING_REAL_SUBMISSIONS")));
    }

    @Test
    void studentRoleIsRejectedWith403() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withUserRoles(
                        get(ENDPOINT)
                                .param(PARAM_TESTS_REPO, VALID_REPO)
                                .param(PARAM_TESTS_PATH, VALID_PATH),
                        "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("FORBIDDEN")));
    }

    @Test
    void microserviceRoleIsRejectedWith403() throws Exception {
        mockMvc.perform(TestServiceIdentity.withServiceIdentity(
                        get(ENDPOINT)
                                .param(PARAM_TESTS_REPO, VALID_REPO)
                                .param(PARAM_TESTS_PATH, VALID_PATH)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("FORBIDDEN")));
    }

    @Test
    void missingAuthenticationHeadersIsRejectedWith401() throws Exception {
        mockMvc.perform(get(ENDPOINT)
                        .param(PARAM_TESTS_REPO, VALID_REPO)
                        .param(PARAM_TESTS_PATH, VALID_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code", is("UNAUTHENTICATED")));
    }

    @Test
    void rejectsPathTraversalInTestsPathWith400() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param(PARAM_TESTS_REPO, VALID_REPO)
                                .param(PARAM_TESTS_PATH, "../x")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is(VALIDATION_ERROR_CODE)));
    }

    @Test
    void rejectsBlankTestsPathWith400() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param(PARAM_TESTS_REPO, VALID_REPO)
                                .param(PARAM_TESTS_PATH, "   ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is(VALIDATION_ERROR_CODE)));
    }

    @Test
    void rejectsMissingTestsPathWith400() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param(PARAM_TESTS_REPO, VALID_REPO)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is(VALIDATION_ERROR_CODE)));
    }

    @Test
    void rejectsInvalidOrMissingTestsRepoWith400() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param(PARAM_TESTS_REPO, "invalid-repo-without-slash")
                                .param(PARAM_TESTS_PATH, VALID_PATH)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is(VALIDATION_ERROR_CODE)));

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param(PARAM_TESTS_PATH, VALID_PATH)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is(VALIDATION_ERROR_CODE)));
    }

    @Test
    void putTeacherReturns200WithUpdatedAssignmentBody() throws Exception {
        final PipelineTargetEntity secondTarget = targetRepository.saveAndFlush(
                new PipelineTargetEntity(
                        null,
                        "Secondary Target",
                        "GITHUB_ACTIONS",
                        "utn-tpi/secondary",
                        "grade.yml",
                        "main",
                        null,
                        "env:GITHUB_ACTIONS_SECONDARY",
                        null,
                        null,
                        true,
                        false,
                        null,
                        Instant.now(),
                        null));

        final String requestBody = """
                {
                  "tests_repo": "%s",
                  "tests_path": "%s",
                  "target_id": %d
                }
                """.formatted(VALID_REPO, VALID_PATH, secondTarget.getId());

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        put(ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.tests_repo", is(VALID_REPO)))
                .andExpect(jsonPath("$.tests_path", is(VALID_PATH)))
                .andExpect(jsonPath("$.available_targets", hasSize(2)))
                .andExpect(jsonPath("$.assigned_target_id", is(secondTarget.getId().intValue())))
                .andExpect(jsonPath("$.effective_target_id", is(secondTarget.getId().intValue())))
                .andExpect(jsonPath("$.locked", is(false)))
                .andExpect(jsonPath("$.lock_reason").value(nullValue()));
    }

    @Test
    void putWithNullTargetIdReturns200AndRevertsToDefault() throws Exception {
        assignments.upsert(VALID_REPO, VALID_PATH, defaultTarget.getId(), TestTeacherIdentity.USER_ID,
                TestOrganizationIds.ORGANIZATION_ID);

        final String requestBody = """
                {
                  "tests_repo": "%s",
                  "tests_path": "%s",
                  "target_id": null
                }
                """.formatted(VALID_REPO, VALID_PATH);

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        put(ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assigned_target_id").value(nullValue()))
                .andExpect(jsonPath("$.effective_target_id", is(defaultTarget.getId().intValue())))
                .andExpect(jsonPath("$.locked", is(false)));
    }

    @Test
    void putWhenRealSubmissionsExistReturns409WithLockedCode() throws Exception {
        final PipelineTargetEntity secondTarget = targetRepository.saveAndFlush(
                new PipelineTargetEntity(
                        null,
                        "Secondary Target",
                        "GITHUB_ACTIONS",
                        "utn-tpi/secondary",
                        "grade.yml",
                        "main",
                        null,
                        "env:GITHUB_ACTIONS_SECONDARY",
                        null,
                        null,
                        true,
                        false,
                        null,
                        Instant.now(),
                        null));

        gradingJobRepository.saveAndFlush(GradingJobEntityTestBuilder.aGradingJobEntity()
                .withJobId(null)
                .withExecutionId(UUID.randomUUID())
                .withInputs(GradingInputsTestBuilder.aGradingInputs()
                        .withTestsRepo(VALID_REPO)
                        .withTestsPath(VALID_PATH)
                        .build())
                .withDryRun(false)
                .build());

        final String requestBody = """
                {
                  "tests_repo": "%s",
                  "tests_path": "%s",
                  "target_id": %d
                }
                """.formatted(VALID_REPO, VALID_PATH, secondTarget.getId());

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        put(ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("SANDBOX_TARGET_ASSIGNMENT_LOCKED")));
    }

    @Test
    void putWhenTargetInactiveReturns422WithNotAssignableCode() throws Exception {
        final PipelineTargetEntity inactiveTarget = targetRepository.saveAndFlush(
                new PipelineTargetEntity(
                        null,
                        "Inactive Target",
                        "GITHUB_ACTIONS",
                        "utn-tpi/inactive",
                        "grade.yml",
                        "main",
                        null,
                        "env:GITHUB_ACTIONS_INACTIVE",
                        null,
                        null,
                        false,
                        false,
                        null,
                        Instant.now(),
                        null));

        final String requestBody = """
                {
                  "tests_repo": "%s",
                  "tests_path": "%s",
                  "target_id": %d
                }
                """.formatted(VALID_REPO, VALID_PATH, inactiveTarget.getId());

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        put(ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("SANDBOX_TARGET_NOT_ASSIGNABLE")));
    }

    @Test
    void putWhenTargetDoesNotExistReturns422WithNotAssignableCode() throws Exception {
        final String requestBody = """
                {
                  "tests_repo": "%s",
                  "tests_path": "%s",
                  "target_id": 99999
                }
                """.formatted(VALID_REPO, VALID_PATH);

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        put(ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("SANDBOX_TARGET_NOT_ASSIGNABLE")));
    }

    @Test
    void putWithDecimalTargetIdReturns400AndAssignsNothing() throws Exception {
        final String requestBody = """
                {
                  "tests_repo": "%s",
                  "tests_path": "%s",
                  "target_id": %d.9
                }
                """.formatted(VALID_REPO, VALID_PATH, defaultTarget.getId());

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        put(ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)))
                .andExpect(status().isBadRequest());

        assertThat(assignmentRepository.count()).isZero();
    }

    @Test
    void putWithIntegerTargetIdStillAssigns() throws Exception {
        final String requestBody = """
                {
                  "tests_repo": "%s",
                  "tests_path": "%s",
                  "target_id": %d
                }
                """.formatted(VALID_REPO, VALID_PATH, defaultTarget.getId());

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        put(ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assigned_target_id", is(defaultTarget.getId().intValue())));
    }

    @Test
    void putWithUnknownPropertyReturns400() throws Exception {
        final String requestBody = """
                {
                  "repo": "%s",
                  "tests_path": "%s",
                  "target_id": 1
                }
                """.formatted(VALID_REPO, VALID_PATH);

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        put(ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void putStudentRoleIsRejectedWith403() throws Exception {
        final String requestBody = """
                {
                  "tests_repo": "%s",
                  "tests_path": "%s",
                  "target_id": 1
                }
                """.formatted(VALID_REPO, VALID_PATH);

        mockMvc.perform(TestTeacherIdentity.withUserRoles(
                        put(ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody),
                        "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("FORBIDDEN")));
    }

    @Test
    void getWithoutDefaultTargetReturns503WithTypedCode() throws Exception {
        targetRepository.deleteAll();

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        get(ENDPOINT)
                                .param(PARAM_TESTS_REPO, VALID_REPO)
                                .param(PARAM_TESTS_PATH, VALID_PATH)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code", is("SANDBOX_PIPELINE_TARGET_UNAVAILABLE")));
    }

    @Test
    void putWithoutDefaultTargetReturns503WithTypedCode() throws Exception {
        targetRepository.deleteAll();

        final String requestBody = """
                {
                  "tests_repo": "%s",
                  "tests_path": "%s",
                  "target_id": null
                }
                """.formatted(VALID_REPO, VALID_PATH);

        mockMvc.perform(TestTeacherIdentity.withTeacherIdentity(
                        put(ENDPOINT)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code", is("SANDBOX_PIPELINE_TARGET_UNAVAILABLE")));
    }

    @Test
    void putWithoutAuthenticationIsRejectedWith401() throws Exception {
        final String requestBody = """
                {
                  "tests_repo": "%s",
                  "tests_path": "%s",
                  "target_id": 1
                }
                """.formatted(VALID_REPO, VALID_PATH);

        mockMvc.perform(put(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code", is("UNAUTHENTICATED")));
    }
}
