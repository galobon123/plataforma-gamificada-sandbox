package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.adapter.GradingProfileAdminService;
import ar.edu.utn.frc.tup.p4.shared.errors.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.shared.errors.TestProblems;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP validation, boundary values, error response contracts and method rejection tests
 * for {@link GradingProfileAdminController} ({@code /admin/grading/profiles}).
 */
class GradingProfileAdminValidationTest {

    private static final String PROFILES_PATH = "/api/sandbox/admin/grading/profiles";
    private static final String PROFILE_BY_ID_PATH = "/api/sandbox/admin/grading/profiles/{id}";
    private static final String CODE_PATH = "$.code";
    private static final String VALIDATION_ERROR = "VALIDATION_ERROR";

    private static final String VALID_IMAGE =
            "ghcr.io/test/runner@sha256:1111111111111111111111111111111111111111111111111111111111111111";

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private GradingProfileAdminService adminService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        adminService = mock(GradingProfileAdminService.class);
        final ProblemFactory problemFactory = TestProblems.factory();
        final GradingProfileAdminController controller = new GradingProfileAdminController(adminService, problemFactory);
        final GlobalExceptionHandler globalHandler = new GlobalExceptionHandler(problemFactory);

        final LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        this.mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(globalHandler)
                .addPlaceholderValue("app.api.private-path", "/api/sandbox")
                .setValidator(validator)
                .build();
    }

    private Map<String, Object> validCardType() {
        final Map<String, Object> selector = new HashMap<>();
        selector.put("field", "classes");
        selector.put("label", "Classes to evaluate");
        selector.put("format", "java-binary-name");
        selector.put("min", 1);
        selector.put("max", 1);

        final Map<String, Object> card = new HashMap<>();
        card.put("id", "classes");
        card.put("label", "Classes");
        card.put("selectors", List.of(selector));
        return card;
    }

    private Map<String, Object> validCreatePayload() {
        final Map<String, Object> map = new HashMap<>();
        map.put("id", "java21-custom");
        map.put("display_name", "Java 21 Custom");
        map.put("image", VALID_IMAGE);
        map.put("desktop_toolchain_image", null);
        map.put("cpus", 1.50);
        map.put("pids", 128);
        map.put("default_timeout_sec", 30);
        map.put("default_memory_mb", 256);
        map.put("max_timeout_sec", 60);
        map.put("max_memory_mb", 512);
        map.put("timeout_options_sec", List.of(30, 60));
        map.put("memory_options_mb", List.of(256, 512));
        map.put("card_types", List.of(validCardType()));
        map.put("active", false);
        return map;
    }

    private Map<String, Object> validUpdatePayload() {
        final Map<String, Object> map = new HashMap<>();
        map.put("display_name", "Java 21 Custom Updated");
        map.put("image", VALID_IMAGE);
        map.put("desktop_toolchain_image", null);
        map.put("cpus", 2.0);
        map.put("pids", 256);
        map.put("default_timeout_sec", 30);
        map.put("default_memory_mb", 256);
        map.put("max_timeout_sec", 60);
        map.put("max_memory_mb", 512);
        map.put("timeout_options_sec", List.of(30, 60));
        map.put("memory_options_mb", List.of(256, 512));
        map.put("card_types", List.of(validCardType()));
        return map;
    }

    // ==========================================
    // POST /admin/grading/profiles Validations
    // ==========================================

    @ParameterizedTest
    @ValueSource(strings = {
            "id",
            "display_name",
            "image",
            "cpus",
            "pids",
            "default_timeout_sec",
            "default_memory_mb",
            "max_timeout_sec",
            "max_memory_mb"
    })
    @DisplayName("POST /admin/grading/profiles rejects omitted mandatory field with 400 VALIDATION_ERROR")
    void createProfileRejectsOmittedMandatoryField(final String omittedField) throws Exception {
        final Map<String, Object> body = validCreatePayload();
        body.remove(omittedField);

        mockMvc.perform(post(PROFILES_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OBJECT_MAPPER.writeValueAsString(body)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));

        verify(adminService, never()).create(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"UPPERCASE", "with spaces", "with_underscores", "-starts-with-dash", "special@char"})
    @DisplayName("POST /admin/grading/profiles rejects invalid profile ID pattern with 400 VALIDATION_ERROR")
    void createProfileRejectsInvalidIdPattern(final String invalidId) throws Exception {
        final Map<String, Object> body = validCreatePayload();
        body.put("id", invalidId);

        mockMvc.perform(post(PROFILES_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OBJECT_MAPPER.writeValueAsString(body)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));

        verify(adminService, never()).create(any());
    }

    // ==========================================
    // PUT /admin/grading/profiles/{id} Validations
    // ==========================================

    @ParameterizedTest
    @ValueSource(strings = {
            "display_name",
            "image",
            "cpus",
            "pids",
            "default_timeout_sec",
            "default_memory_mb",
            "max_timeout_sec",
            "max_memory_mb"
    })
    @DisplayName("PUT /admin/grading/profiles/{id} rejects omitted mandatory field with 400 VALIDATION_ERROR")
    void updateProfileRejectsOmittedMandatoryField(final String omittedField) throws Exception {
        final Map<String, Object> body = validUpdatePayload();
        body.remove(omittedField);

        mockMvc.perform(put(PROFILE_BY_ID_PATH, "java21-custom")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OBJECT_MAPPER.writeValueAsString(body)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath(CODE_PATH, is(VALIDATION_ERROR)));

        verify(adminService, never()).updateFromStored(any(), any());
    }
}
