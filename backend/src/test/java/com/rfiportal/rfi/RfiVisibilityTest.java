package com.rfiportal.rfi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.user.UserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class RfiVisibilityTest extends WorkflowTestSupport {

    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;

    /** Syncs the vendor user (any authenticated call does) and inserts a vendor row with the given status. */
    private RequestPostProcessor vendor(String sub, String vendorStatus) throws Exception {
        RequestPostProcessor v = as(sub, "vendor_role");
        mvc.perform(get("/api/vendor/rfis").with(v));
        UUID userId = users.findByKeycloakSub(sub).orElseThrow().getId();
        jdbc.update("insert into vendors (id, user_id, company_name, contact_email, status) values (?,?,?,?,?)",
                UUID.randomUUID(), userId, "Co " + sub, sub + "@example.com", vendorStatus);
        return v;
    }

    @Test
    void qualifiedVendor_seesPublishedRfi() throws Exception {
        UUID id = publishedRfi();
        RequestPostProcessor v = vendor("sub-vis-q", "QUALIFIED");

        JsonNode list = json.readTree(mvc.perform(get("/api/vendor/rfis").with(v)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        List<String> ids = new ArrayList<>();
        list.forEach(n -> ids.add(n.get("id").asText()));
        assertThat(ids).contains(id.toString());

        JsonNode one = json.readTree(mvc.perform(get("/api/vendor/rfis/" + id).with(v)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(one.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("id", "rfiNumber", "title", "description", "surveyJson", "closeAt", "status");
        assertThat(one.get("status").asText()).isEqualTo("PUBLISHED");
        assertThat(json.readTree(one.get("surveyJson").asText())).isEqualTo(json.readTree(SURVEY));
        for (JsonNode n : list) {
            assertThat(n.has("createdBy")).isFalse();
        }
    }

    @Test
    void vendorSeesFrozenVersion_notLaterDraft() throws Exception {
        UUID id = publishedRfi();
        RequestPostProcessor v = vendor("sub-vis-frozen", "QUALIFIED");
        // published RFIs are not editable; mutate the draft column directly to prove the vendor view reads the version
        jdbc.update("update rfis set survey_json = '{\"pages\":[],\"leak\":\"DRAFT\"}'::jsonb where id = ?", id);
        String body = mvc.perform(get("/api/vendor/rfis/" + id).with(v)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("DRAFT\\\"").contains("One");
    }

    @Test
    void unqualifiedVendor_getsNotFound_forPublishedRfi() throws Exception {
        UUID id = publishedRfi();
        for (String st : List.of("REGISTERED", "DOCS_SUBMITTED", "REJECTED", "EXPIRED")) {
            RequestPostProcessor v = vendor("sub-vis-" + st, st);
            mvc.perform(get("/api/vendor/rfis/" + id).with(v)).andExpect(status().isNotFound());
            String list = mvc.perform(get("/api/vendor/rfis").with(v)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(list).doesNotContain(id.toString());
        }
        // vendor without any vendor row
        RequestPostProcessor none = as("sub-vis-none", "vendor_role");
        mvc.perform(get("/api/vendor/rfis/" + id).with(none)).andExpect(status().isNotFound());
    }

    @Test
    void vendor_getsNotFound_forApprovedButUnpublishedRfi() throws Exception {
        RequestPostProcessor v = vendor("sub-vis-unpub", "QUALIFIED");
        UUID approved = newRfiWithSurvey();
        act(approved, "submit", sme()).andExpect(status().isOk());
        act(approved, "approve", legal()).andExpect(status().isOk());
        UUID draft = newRfiWithSurvey();
        UUID closed = publishedRfi();
        act(closed, "close", sme()).andExpect(status().isOk());
        for (UUID id : List.of(approved, draft, closed)) {
            mvc.perform(get("/api/vendor/rfis/" + id).with(v)).andExpect(status().isNotFound());
        }
        mvc.perform(get("/api/vendor/rfis/" + UUID.randomUUID()).with(v)).andExpect(status().isNotFound());
        String list = mvc.perform(get("/api/vendor/rfis").with(v)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(list).doesNotContain(approved.toString(), draft.toString(), closed.toString());
    }

    @Test
    void staffAndAnonymous_cannotUseVendorEndpoints() throws Exception {
        mvc.perform(get("/api/vendor/rfis")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vendor/rfis/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vendor/rfis").with(sme())).andExpect(status().isForbidden());
        mvc.perform(get("/api/vendor/rfis/" + UUID.randomUUID()).with(legal())).andExpect(status().isForbidden());
    }
}
