package ar.edu.utn.frc.tup.p4.sqlops;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationException;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlWorkRecord;
import ar.edu.utn.frc.tup.p4.sqlops.usecase.SqlOperationService;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.sql.allowed-clients=practical-test")
@ActiveProfiles("test")
class SqlOperationHttpContractTest {
    private static final String PATH = "/api/sandbox/sql/operations";
    private static final String ORGANIZATION_REQUIRED = "https://tpi.utn.frc/errors/organization-required";
    @Autowired private WebApplicationContext context;
    @Autowired private ar.edu.utn.frc.tup.p4.authz.OrganizationRequestFilter organizationFilter;
    @MockitoBean private SqlOperationService operations;
    private MockMvc http;

    @BeforeEach
    void http() {
        http = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(organizationFilter).apply(SecurityMockMvcConfigurers.springSecurity()).build();
    }

    @Test
    void onlyTheExplicitlyAuthorizedServiceCanCreateWork() throws Exception {
        SqlOperationInput input = SqlOperationFixtures.input(UUID.randomUUID());
        String body = SqlJson.MAPPER.writeValueAsString(input);
        http.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        http.perform(withOrganization(post(PATH)).header("X-Principal-Type", "user").header("X-User-Id", "student")
                .header("X-User-Roles", "STUDENT").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        http.perform(withOrganization(post(PATH)).header("X-Principal-Type", "service").header("X-Service-Id", "practical-test")
                .header("X-Service-Scopes", "MS").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        http.perform(service(post(PATH), "foreign").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        verifyNoInteractions(operations);

        when(operations.create(eq("practical-test"), any())).thenReturn(new SqlWorkRecord(input.operationId(), "practical-test",
                input, "fixture/sql@sha256:" + "a".repeat(64), SqlWorkRecord.State.QUEUED, null, 0, null, Instant.now(), Instant.now()));
        http.perform(service(post(PATH), "practical-test").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.operation_id").value(input.operationId().toString()))
                .andExpect(jsonPath("$.engine_version").value(SqlOperationInput.ENGINE_VERSION))
                .andExpect(jsonPath("$.runner_image").isString()).andExpect(jsonPath("$.created_at").exists())
                .andExpect(jsonPath("$.request_json").doesNotExist()).andExpect(jsonPath("$.material").doesNotExist());
    }

    @Test
    void everyHandlerRejectsAServiceWithoutTheScopeAndAUserBeforeTouchingTheUseCase() throws Exception {
        UUID id = UUID.randomUUID();
        String create = SqlJson.MAPPER.writeValueAsString(SqlOperationFixtures.input(id));
        List<MockHttpServletRequestBuilder> handlers = List.of(
                post(PATH).contentType(MediaType.APPLICATION_JSON).content(create),
                post(PATH + "/cancel-visible").contentType(MediaType.APPLICATION_JSON).content("{\"context_id\":\"attempt:1\"}"),
                get(PATH + "/capability"), get(PATH + "/" + id), delete(PATH + "/" + id), post(PATH + "/" + id + "/retry"));
        for (MockHttpServletRequestBuilder request : handlers) {
            http.perform(withOrganization(request).header("X-Principal-Type", "user").header("X-User-Id", "teacher")
                    .header("X-User-Roles", "TEACHER")).andExpect(status().isForbidden());
            http.perform(withOrganization(request).header("X-Principal-Type", "service").header("X-Service-Id", "practical-test")
                    .header("X-Service-Scopes", "MS")).andExpect(status().isForbidden());
        }
        verifyNoInteractions(operations);
    }

    @Test
    void capabilityIsSnakeCaseAndMalformedInputDoesNotReflectPrivateMaterial() throws Exception {
        when(operations.available()).thenReturn(false);
        http.perform(service(get(PATH + "/capability"), "practical-test"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.engine_version").value(SqlOperationInput.ENGINE_VERSION))
                .andExpect(jsonPath("$.available").value(false)).andExpect(jsonPath("$.engineVersion").doesNotExist());
        http.perform(service(post(PATH), "practical-test").contentType(MediaType.APPLICATION_JSON)
                .content("{\"schema_version\":999,\"answer\":\"private-material\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").value("The request body is not valid JSON of the expected shape."));
    }

    @ParameterizedTest
    @CsvSource({"NOT_FOUND,404", "CONFLICT,409", "BAD_INPUT,400", "CAPACITY,429", "UNAVAILABLE,503"})
    void everyOperationFailureKeepsItsOwnStatusAndStableProblemType(SqlOperationException.Code code, int status)
            throws Exception {
        SqlOperationInput input = SqlOperationFixtures.input(UUID.randomUUID());
        when(operations.create(eq("practical-test"), any())).thenThrow(new SqlOperationException(code));
        String type = "urn:sandbox:sql:" + code.name().toLowerCase(Locale.ROOT);
        http.perform(service(post(PATH), "practical-test").contentType(MediaType.APPLICATION_JSON)
                .content(SqlJson.MAPPER.writeValueAsString(input)))
                .andExpect(status().is(status)).andExpect(jsonPath("$.type").value(type))
                .andExpect(jsonPath("$.detail").value("SQL operation " + code.name().toLowerCase(Locale.ROOT)));
    }

    @Test
    void capabilityNeedsNoOrganizationButEveryOtherOperationStillDoes() throws Exception {
        when(operations.available()).thenReturn(true);
        http.perform(serviceWithoutOrganization(get(PATH + "/capability")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.available").value(true));
        UUID id = UUID.randomUUID();
        String body = SqlJson.MAPPER.writeValueAsString(SqlOperationFixtures.input(id));
        http.perform(serviceWithoutOrganization(post(PATH)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.type").value(ORGANIZATION_REQUIRED));
        http.perform(serviceWithoutOrganization(get(PATH + "/" + id)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.type").value(ORGANIZATION_REQUIRED));
    }

    private static MockHttpServletRequestBuilder serviceWithoutOrganization(MockHttpServletRequestBuilder request) {
        return request.header("X-Principal-Type", "service").header("X-Service-Id", "practical-test")
                .header("X-Service-Scopes", "MS,sandbox.executions.use");
    }

    private static MockHttpServletRequestBuilder withOrganization(MockHttpServletRequestBuilder request) {
        return request.header("X-Organization-Id", TestOrganizationIds.ORGANIZATION_ID.toString());
    }

    private static MockHttpServletRequestBuilder service(MockHttpServletRequestBuilder request, String serviceId) {
        return withOrganization(request).header("X-Principal-Type", "service").header("X-Service-Id", serviceId)
                .header("X-Service-Scopes", "MS,sandbox.executions.use");
    }

    @Test
    void allOwnedWireRecordsHaveExplicitSnakeCaseFields() throws Exception {
        for (Class<?> type : java.util.List.of(
                ar.edu.utn.frc.tup.p4.sqlops.adapter.controller.SqlOperationController.SqlOperationResponse.class,
                ar.edu.utn.frc.tup.p4.sqlops.adapter.controller.SqlOperationController.SqlCapabilityResponse.class)) {
            for (var field : type.getRecordComponents()) {
                var annotation = type.getDeclaredField(field.getName()).getAnnotation(com.fasterxml.jackson.annotation.JsonProperty.class);
                org.assertj.core.api.Assertions.assertThat(annotation).isNotNull();
                org.assertj.core.api.Assertions.assertThat(annotation.value()).matches("[a-z][a-z0-9]*(?:_[a-z0-9]+)*");
            }
        }
    }}
