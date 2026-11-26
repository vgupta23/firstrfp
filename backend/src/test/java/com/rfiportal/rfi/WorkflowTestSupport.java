package com.rfiportal.rfi;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.AbstractIntegrationTest;
import com.rfiportal.user.UserAccount;
import com.rfiportal.user.UserRepository;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

public abstract class WorkflowTestSupport extends AbstractIntegrationTest {

    @Autowired protected ObjectMapper json;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected UserRepository users;

    /** A vendor with a synced user account and a vendor row in the given status. */
    public record TestVendor(UUID vendorId, UUID userId, RequestPostProcessor caller) {}

    protected TestVendor newVendor(String sub, String vendorStatus) {
        UUID userId = users.findByKeycloakSub(sub)
                .orElseGet(() -> users.saveAndFlush(new UserAccount(UUID.randomUUID(), sub, sub + "@example.com")))
                .getId();
        UUID vendorId = UUID.randomUUID();
        jdbc.update("insert into vendors (id, user_id, company_name, contact_email, status) values (?,?,?,?,?)",
                vendorId, userId, "Co " + sub, sub + "@example.com", vendorStatus);
        return new TestVendor(vendorId, userId, as(sub, "vendor_role"));
    }

    protected RequestPostProcessor as(String sub, String role) {
        return jwt().jwt(j -> j.subject(sub)
                        .claim("email", sub + "@example.com")
                        .claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(Locale.ROOT)));
    }

    protected RequestPostProcessor sme() { return as("sub-wf-sme", "sme_role"); }
    protected RequestPostProcessor otherSme() { return as("sub-wf-sme2", "sme_role"); }
    protected RequestPostProcessor legal() { return as("sub-wf-legal", "legal_role"); }
    protected RequestPostProcessor admin() { return as("sub-wf-admin", "admin_role"); }

    protected static final String SURVEY =
            "{\"pages\":[{\"name\":\"page1\",\"elements\":[{\"type\":\"text\",\"name\":\"q1\",\"title\":\"One\"}]}]}";

    protected UUID newRfi() throws Exception {
        String res = mvc.perform(post("/api/rfis").with(sme()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Workflow RFI\",\"description\":\"d\",\"closeAt\":\""
                                + java.time.Instant.now().plus(java.time.Duration.ofDays(30)) + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(res).get("id").asText());
    }

    protected UUID newRfiWithSurvey() throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), SURVEY).andExpect(status().isOk());
        return id;
    }

    protected ResultActions putSurvey(UUID id, RequestPostProcessor who, String surveyJson) throws Exception {
        return mvc.perform(put("/api/rfis/" + id + "/survey").with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("surveyJson", surveyJson))));
    }

    protected ResultActions act(UUID id, String action, RequestPostProcessor who) throws Exception {
        return mvc.perform(post("/api/rfis/" + id + "/" + action).with(who));
    }

    protected ResultActions ret(UUID id, RequestPostProcessor who, String comment) throws Exception {
        return mvc.perform(post("/api/rfis/" + id + "/return").with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(comment == null ? Map.of() : Map.of("comment", comment))));
    }

    protected UUID publishedRfi() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "approve", legal()).andExpect(status().isOk());
        act(id, "publish", sme()).andExpect(status().isOk());
        return id;
    }
}
