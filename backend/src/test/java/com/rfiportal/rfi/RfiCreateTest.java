package com.rfiportal.rfi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.AbstractIntegrationTest;
import com.rfiportal.audit.AuditService;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class RfiCreateTest extends AbstractIntegrationTest {

    @Autowired
    AuditService audit;

    @Autowired
    ObjectMapper json;

    private RequestPostProcessor as(String sub, String role) {
        return jwt().jwt(j -> j.subject(sub)
                        .claim("email", sub + "@example.com")
                        .claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(Locale.ROOT)));
    }

    @Test
    void create_asSme_returnsDraftWithNumber() throws Exception {
        String body = mvc.perform(post("/api/rfis").with(as("sub-rfi-sme", "sme_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Cloud hosting\",\"description\":\"Need hosting\",\"closeAt\":\"2030-01-01T00:00:00Z\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.title").value("Cloud hosting"))
                .andExpect(jsonPath("$.rfiNumber").value(org.hamcrest.Matchers.matchesPattern("RFI-\\d{4}-\\d{4}")))
                .andReturn().getResponse().getContentAsString();
        JsonNode node = json.readTree(body);
        UUID id = UUID.fromString(node.get("id").asText());
        assertThat(audit.history("RFI", id)).extracting("action").containsExactly("RFI_CREATED");
    }

    @Test
    void create_twice_givesDistinctNumbers() throws Exception {
        String a = createTitle("A");
        String b = createTitle("B");
        assertThat(a).isNotEqualTo(b);
    }

    private String createTitle(String title) throws Exception {
        String body = mvc.perform(post("/api/rfis").with(as("sub-rfi-sme", "sme_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("rfiNumber").asText();
    }

    @Test
    void create_asVendor_returns403() throws Exception {
        mvc.perform(post("/api/rfis").with(as("sub-rfi-vendor", "vendor_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void create_blankTitle_returns400() throws Exception {
        mvc.perform(post("/api/rfis").with(as("sub-rfi-sme", "sme_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"  \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void create_tooLongTitle_returns400() throws Exception {
        mvc.perform(post("/api/rfis").with(as("sub-rfi-sme", "sme_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + "x".repeat(513) + "\"}"))
                .andExpect(status().isBadRequest());
    }
}
