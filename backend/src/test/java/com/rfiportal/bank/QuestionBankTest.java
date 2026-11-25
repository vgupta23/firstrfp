package com.rfiportal.bank;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.AbstractIntegrationTest;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class QuestionBankTest extends AbstractIntegrationTest {

    @Autowired
    ObjectMapper json;

    private RequestPostProcessor as(String sub, String role) {
        return jwt().jwt(j -> j.subject(sub)
                        .claim("email", sub + "@example.com")
                        .claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(Locale.ROOT)));
    }

    private String body(String category, List<String> tags, String questionJson) throws Exception {
        return json.writeValueAsString(Map.of("category", category, "tags", tags, "questionJson", questionJson));
    }

    private static String q(String name, String title) {
        return "{\"type\":\"text\",\"name\":\"" + name + "\",\"title\":\"" + title + "\"}";
    }

    private String create(String role, String category, List<String> tags, String questionJson) throws Exception {
        String res = mvc.perform(post("/api/bank").with(as("sub-bank-" + role, role))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(category, tags, questionJson)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asText();
    }

    @Test
    void sme_canCreateAndSearchByCategory() throws Exception {
        String cat = "cat-" + UUID.randomUUID();
        mvc.perform(post("/api/bank").with(as("sub-bank-sme", "sme_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(cat, List.of("a"), q("n1", "First"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.category").value(cat))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.questionJson").exists());
        create("sme_role", "other-" + UUID.randomUUID(), List.of(), q("n2", "Second"));

        mvc.perform(get("/api/bank").param("category", cat).with(as("sub-bank-sme", "sme_role")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].category").value(cat));
    }

    @Test
    void questionJsonWithTrailingGarbage_400() throws Exception {
        for (String bad : List.of(q("tg", "T") + " garbage", q("tg", "T") + q("tg2", "T"),
                q("tg", "T\\u0000x"))) {
            mvc.perform(post("/api/bank").with(as("sub-bank-sme_role", "sme_role"))
                            .contentType(MediaType.APPLICATION_JSON).content(body("c", List.of(), bad)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void legal_canCreate() throws Exception {
        create("legal_role", "cat-" + UUID.randomUUID(), List.of(), q("n3", "Legal q"));
    }

    @Test
    void tags_roundTrip() throws Exception {
        String cat = "cat-" + UUID.randomUUID();
        create("sme_role", cat, List.of("security", "iso27001"), q("n4", "Tagged"));
        mvc.perform(get("/api/bank").param("category", cat).with(as("sub-bank-sme", "sme_role")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tags[0]").value("security"))
                .andExpect(jsonPath("$[0].tags[1]").value("iso27001"));
    }

    @Test
    void search_q_matchesTitleNameOrCategory_caseInsensitive() throws Exception {
        String tok = "Zq" + UUID.randomUUID().toString().substring(0, 8);
        create("sme_role", "plain-" + UUID.randomUUID(), List.of(), q("x1", "About " + tok + " here"));
        create("sme_role", "plain-" + UUID.randomUUID(), List.of(), q("name_" + tok, "T"));
        create("sme_role", "cat_" + tok, List.of(), q("x3", "T"));
        create("sme_role", "plain-" + UUID.randomUUID(), List.of(), q("x4", "unrelated"));

        mvc.perform(get("/api/bank").param("q", tok.toLowerCase(Locale.ROOT)).with(as("sub-bank-sme", "sme_role")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));
    }

    @Test
    void invalidJson_returns400() throws Exception {
        for (String bad : List.of("{not json", "{\"type\":\"text\"}", "{\"name\":\"a\"}", "[1]", "\"s\"", "{\"name\":\"\",\"type\":\"text\"}")) {
            mvc.perform(post("/api/bank").with(as("sub-bank-sme", "sme_role"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body("c", List.of(), bad)))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void vendor_cannotReadBank_returns403() throws Exception {
        mvc.perform(get("/api/bank").with(as("sub-bank-vendor", "vendor_role"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/bank").with(as("sub-bank-vendor", "vendor_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("c", List.of(), q("a", "b"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void unauthenticated_returns401() throws Exception {
        mvc.perform(get("/api/bank")).andExpect(status().isUnauthorized());
    }

    @Test
    void sme_cannotPutOrDelete_returns403() throws Exception {
        String id = create("sme_role", "cat-" + UUID.randomUUID(), List.of(), q("n5", "t"));
        mvc.perform(put("/api/bank/" + id).with(as("sub-bank-sme", "sme_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("c", List.of(), q("n5", "t"))))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/bank/" + id).with(as("sub-bank-sme", "sme_role"))).andExpect(status().isForbidden());
    }

    @Test
    void legalAndAdmin_canUpdate() throws Exception {
        String cat = "cat-" + UUID.randomUUID();
        String id = create("sme_role", cat, List.of("a"), q("n6", "old"));
        mvc.perform(put("/api/bank/" + id).with(as("sub-bank-legal", "legal_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(cat, List.of("b"), q("n6", "new"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tags[0]").value("b"));
        mvc.perform(put("/api/bank/" + id).with(as("sub-bank-admin", "admin_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(cat, List.of("c"), q("n6", "newer"))))
                .andExpect(status().isOk());
        mvc.perform(put("/api/bank/" + UUID.randomUUID()).with(as("sub-bank-admin", "admin_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(cat, List.of("c"), q("n6", "x"))))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/bank/" + id).with(as("sub-bank-admin", "admin_role"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(cat, List.of("c"), "nope")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void delete_isSoft_itemHiddenFromList() throws Exception {
        String cat = "cat-" + UUID.randomUUID();
        String id = create("sme_role", cat, List.of(), q("n7", "t"));
        mvc.perform(delete("/api/bank/" + id).with(as("sub-bank-legal", "legal_role"))).andExpect(status().isNoContent());
        mvc.perform(get("/api/bank").param("category", cat).with(as("sub-bank-sme", "sme_role")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(delete("/api/bank/" + UUID.randomUUID()).with(as("sub-bank-legal", "legal_role")))
                .andExpect(status().isNotFound());
    }

    @Test
    void questionJson_over64KB_400_butJustUnderIsAccepted() throws Exception {
        String pad = "x".repeat(70_000);
        mvc.perform(post("/api/bank").with(as("sub-bank-sme", "sme_role")).contentType(MediaType.APPLICATION_JSON)
                        .content(body("c", List.of(), q("big", pad))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/bank").with(as("sub-bank-sme", "sme_role")).contentType(MediaType.APPLICATION_JSON)
                        .content(body("c", List.of(), q("ok", "x".repeat(60_000)))))
                .andExpect(status().isCreated());
    }
}
