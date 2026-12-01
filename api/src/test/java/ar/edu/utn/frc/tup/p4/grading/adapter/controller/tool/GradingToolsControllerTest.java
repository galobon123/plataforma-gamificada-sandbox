package ar.edu.utn.frc.tup.p4.grading.adapter.controller.tool;

import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import ar.edu.utn.frc.tup.p4.security.TestTeacherIdentity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Map;

import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class GradingToolsControllerTest {

    private static final String BASE_PATH = "/api/sandbox/grading/tools";
    private static final String VALIDATE_PATH = BASE_PATH + "/validate";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    // --- GET /grading/tools ---

    @Test
    @DisplayName("a teacher can list the predefined tools catalog")
    void teacherListsToolsCatalog() throws Exception {
        mockMvc.perform(asTeacher(get(BASE_PATH)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.tools", hasSize(1)))
                .andExpect(jsonPath("$.tools[0].id").value("pmd"))
                .andExpect(jsonPath("$.tools[0].version").value("2.0.0"))
                .andExpect(jsonPath("$.tools[0].name").value("Clases sobrecargadas"))
                .andExpect(jsonPath("$.tools[0].supported_languages", hasItem("java")))
                .andExpect(jsonPath("$.tools[0].parameters", hasSize(2)))
                .andExpect(jsonPath("$.tools[0].parameters[0].name").value("max_methods"))
                .andExpect(jsonPath("$.tools[0].parameters[0].display_name").value("Límite de métodos"))
                .andExpect(jsonPath("$.tools[0].parameters[0].type").value("integer"))
                .andExpect(jsonPath("$.tools[0].parameters[0].min").value(1))
                .andExpect(jsonPath("$.tools[0].parameters[0].max").value(1000))
                .andExpect(jsonPath("$.tools[0].parameters[0].default_value").value(20))
                .andExpect(jsonPath("$.tools[0].parameters[1].name").value("max_class_lines"))
                .andExpect(jsonPath("$.tools[0].parameters[1].display_name").value("Límite de líneas de clase"))
                .andExpect(jsonPath("$.tools[0].parameters[1].type").value("integer"))
                .andExpect(jsonPath("$.tools[0].parameters[1].min").value(1))
                .andExpect(jsonPath("$.tools[0].parameters[1].max").value(100000))
                .andExpect(jsonPath("$.tools[0].parameters[1].default_value").value(300));
    }

    @Test
    @DisplayName("a service with MS and sandbox.executions.use scope can list the tools catalog")
    void serviceListsToolsCatalog() throws Exception {
        mockMvc.perform(asService(get(BASE_PATH)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tools", hasSize(1)))
                .andExpect(jsonPath("$.tools[0].id").value("pmd"));
    }

    @Test
    @DisplayName("an anonymous request to GET /grading/tools is rejected with 401 UNAUTHENTICATED")
    void anonymousListToolsRejectedWith401() throws Exception {
        mockMvc.perform(get(BASE_PATH))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("a student is rejected with 403 FORBIDDEN when listing tools")
    void studentListingToolsRejectedWith403() throws Exception {
        mockMvc.perform(TestTeacherIdentity.withUserRoles(get(BASE_PATH), "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("a service without sandbox.executions.use scope is rejected with 403 FORBIDDEN")
    void serviceWithoutExecutionsScopeRejectedWith403() throws Exception {
        mockMvc.perform(get(BASE_PATH)
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "other-worker")
                        .header("X-Service-Scopes", "MS,other.scope"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // --- POST /grading/tools/validate ---

    @Test
    @DisplayName("valid tool configuration returns 200 with valid: true and empty errors")
    void validateValidToolConfigReturns200() throws Exception {
        final Map<String, Object> body = Map.of(
                "tool", "pmd",
                "version", "2.0.0",
                "language", "java",
                "parameters", Map.of("max_methods", 20, "max_class_lines", 300));

        mockMvc.perform(asTeacher(post(VALIDATE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(body))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.errors", empty()));
    }

    @Test
    @DisplayName("valid tool configuration also accepts tool_id alias")
    void validateValidToolConfigWithToolIdAlias() throws Exception {
        final Map<String, Object> body = Map.of(
                "tool_id", "pmd",
                "language", "java");

        mockMvc.perform(asService(post(VALIDATE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(body))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.errors", empty()));
    }

    @Test
    @DisplayName("unknown tool returns 200 with valid: false and descriptive error message")
    void validateUnknownToolReturnsFalse() throws Exception {
        final Map<String, Object> body = Map.of(
                "tool", "unknown_tool",
                "language", "java");

        mockMvc.perform(asTeacher(post(VALIDATE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(body))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errors[0]").value("La herramienta 'unknown_tool' no existe en el catálogo."));
    }

    @Test
    @DisplayName("unsupported language returns 200 with valid: false and descriptive error message")
    void validateUnsupportedLanguageReturnsFalse() throws Exception {
        final Map<String, Object> body = Map.of(
                "tool", "pmd",
                "language", "python");

        mockMvc.perform(asTeacher(post(VALIDATE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(body))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errors[0]").value("La herramienta 'pmd' no aplica al lenguaje 'python'."));
    }

    @Test
    @DisplayName("parameter out of bounds returns 200 with valid: false and parameter error")
    void validateOutOfBoundsParameterReturnsFalse() throws Exception {
        final Map<String, Object> body = Map.of(
                "tool", "pmd",
                "language", "java",
                "parameters", Map.of("max_methods", 0));

        mockMvc.perform(asTeacher(post(VALIDATE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(body))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.errors[0]").value("El parámetro 'max_methods' debe estar entre 1 y 1000."));
    }

    @Test
    @DisplayName("anonymous request to validate is rejected with 401 UNAUTHENTICATED")
    void anonymousValidateRejectedWith401() throws Exception {
        final Map<String, Object> body = Map.of("tool", "pmd", "language", "java");

        mockMvc.perform(post(VALIDATE_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(body)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("student is rejected with 403 FORBIDDEN when validating tool")
    void studentValidateRejectedWith403() throws Exception {
        final Map<String, Object> body = Map.of("tool", "pmd", "language", "java");

        mockMvc.perform(TestTeacherIdentity.withUserRoles(
                        post(VALIDATE_PATH)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(JSON.writeValueAsString(body)),
                        "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    private static MockHttpServletRequestBuilder asTeacher(final MockHttpServletRequestBuilder builder) {
        return TestTeacherIdentity.withTeacherIdentity(builder);
    }

    private static MockHttpServletRequestBuilder asService(final MockHttpServletRequestBuilder builder) {
        return TestServiceIdentity.withServiceIdentity(builder);
    }
}
