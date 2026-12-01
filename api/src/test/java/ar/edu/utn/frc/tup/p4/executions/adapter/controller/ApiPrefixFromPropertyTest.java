package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import ar.edu.utn.frc.tup.p4.security.TestServiceIdentity;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Proves the controller routes come from {@code app.api.private-path}
 * and not from a literal: overriding the property moves the endpoints.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "app.api.private-path=/custom/prefix")
class ApiPrefixFromPropertyTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void setUpMockMvc() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(this.webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(TestServiceIdentity.withServiceIdentity(get("/")))
                .build();
    }

    @Test
    void executionsAnswerUnderTheConfiguredPrefix() throws Exception {
        mockMvc.perform(get("/custom/prefix/executions/{id}", UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SANDBOX_EXECUTION_NOT_FOUND"));
    }

    @Test
    void theDefaultPrefixNoLongerAnswersWhenTheOverrideIsSet() throws Exception {
        mockMvc.perform(get("/api/sandbox/executions/{id}", UUID.randomUUID()))
                .andExpect(jsonPath("$.code").value(not("SANDBOX_EXECUTION_NOT_FOUND")));
    }
}
