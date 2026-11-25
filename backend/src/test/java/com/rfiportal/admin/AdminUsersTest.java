package com.rfiportal.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rfiportal.AbstractIntegrationTest;
import com.rfiportal.audit.AuditService;
import com.rfiportal.notify.FakeKeycloakAdminClient;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class AdminUsersTest extends AbstractIntegrationTest {

    @Autowired FakeKeycloakAdminClient kc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuditService audit;

    @BeforeEach
    void reset() {
        kc.reset();
    }

    private RequestPostProcessor as(String sub, String role) {
        return jwt().jwt(j -> j.subject(sub)
                        .claim("email", sub + "@example.com")
                        .claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(Locale.ROOT)));
    }

    private RequestPostProcessor admin() { return as("kc-admin-1", "admin_role"); }

    private long auditCount(String sub, String action) {
        UUID id = UUID.nameUUIDFromBytes(sub.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return audit.history("USER", id).stream().filter(a -> a.getAction().equals(action)).count();
    }

    @Test
    void roleMatrix_listUsers() throws Exception {
        mvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());
        for (String r : List.of("sme_role", "legal_role", "vendor_role")) {
            mvc.perform(get("/api/admin/users").with(as("s-" + r, r))).andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/users").with(as("s-" + r, r)).contentType(MediaType.APPLICATION_JSON)
                    .content("{}")).andExpect(status().isForbidden());
            mvc.perform(put("/api/admin/users/x/roles").with(as("s-" + r, r)).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"roles\":[\"sme_role\"]}")).andExpect(status().isForbidden());
            mvc.perform(put("/api/admin/users/x/enabled").with(as("s-" + r, r)).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"enabled\":false}")).andExpect(status().isForbidden());
        }
        kc.addUser("u1", "a@example.com", "A", "One", true, Set.of("sme_role"));
        kc.addUser("v1", "v@example.com", "V", "Vendor", true, Set.of("vendor_role"));
        mvc.perform(get("/api/admin/users").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("u1"))
                .andExpect(jsonPath("$[0].email").value("a@example.com"))
                .andExpect(jsonPath("$[0].enabled").value(true))
                .andExpect(jsonPath("$[0].roles[0]").value("sme_role"));
    }

    @Test
    void pagination_bounds() throws Exception {
        for (int i = 0; i < 3; i++) {
            kc.addUser("p" + i, "p" + i + "@example.com", "P", "N", true, Set.of("sme_role"));
        }
        mvc.perform(get("/api/admin/users").param("first", "1").param("max", "1").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value("p1"));
        for (String[] bad : new String[][] {{"max", "101"}, {"max", "0"}, {"first", "-1"}}) {
            mvc.perform(get("/api/admin/users").param(bad[0], bad[1]).with(admin())).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/admin/users").param("max", "100").with(admin())).andExpect(status().isOk());
    }

    @Test
    void setRoles_callsKeycloakAdminClient_andAudits() throws Exception {
        kc.addUser("r1", "r1@example.com", "R", "One", true, Set.of("sme_role"));
        mvc.perform(put("/api/admin/users/r1/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"legal_role\",\"sme_role\"]}"))
                .andExpect(status().isOk());
        assertThat(kc.rolesOf("r1")).containsExactlyInAnyOrder("legal_role", "sme_role");
        assertThat(auditCount("r1", "USER_ROLES_CHANGED")).isEqualTo(1);
    }

    @Test
    void setRoles_rejections() throws Exception {
        kc.addUser("r2", "r2@example.com", "R", "Two", true, Set.of("sme_role"));
        kc.addUser("v2", "v2@example.com", "V", "Two", true, Set.of("vendor_role"));
        for (String body : List.of("{\"roles\":[\"vendor_role\"]}", "{\"roles\":[]}", "{\"roles\":[\"bogus\"]}",
                "{\"roles\":[\"sme_role\",\"vendor_role\"]}", "{}")) {
            mvc.perform(put("/api/admin/users/r2/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(status().isBadRequest());
        }
        assertThat(kc.rolesOf("r2")).containsExactly("sme_role");
        mvc.perform(put("/api/admin/users/v2/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"roles\":[\"sme_role\"]}")).andExpect(status().isNotFound());
        mvc.perform(put("/api/admin/users/missing/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"roles\":[\"sme_role\"]}")).andExpect(status().isNotFound());
        assertThat(kc.rolesOf("v2")).containsExactly("vendor_role");
    }

    @Test
    void selfDemotion_409_butKeepingAdminAllowed() throws Exception {
        kc.addUser("kc-admin-1", "me@example.com", "Me", "Admin", true, Set.of("admin_role"));
        mvc.perform(put("/api/admin/users/kc-admin-1/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"legal_role\"]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("You cannot remove your own admin role"));
        assertThat(kc.rolesOf("kc-admin-1")).containsExactly("admin_role");
        mvc.perform(put("/api/admin/users/kc-admin-1/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"roles\":[\"admin_role\",\"legal_role\"]}")).andExpect(status().isOk());
    }

    @Test
    void disableSelf_409_disableOther_audits() throws Exception {
        kc.addUser("kc-admin-1", "me@example.com", "Me", "Admin", true, Set.of("admin_role"));
        kc.addUser("e1", "e1@example.com", "E", "One", true, Set.of("legal_role"));
        mvc.perform(put("/api/admin/users/kc-admin-1/enabled").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("You cannot disable your own account"));
        mvc.perform(put("/api/admin/users/e1/enabled").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}")).andExpect(status().isOk());
        assertThat(kc.isEnabled("e1")).isFalse();
        assertThat(auditCount("e1", "USER_ENABLED_CHANGED")).isEqualTo(1);
        kc.addUser("v3", "v3@example.com", "V", "Three", true, Set.of("vendor_role"));
        mvc.perform(put("/api/admin/users/v3/enabled").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}")).andExpect(status().isNotFound());
        mvc.perform(put("/api/admin/users/e1/enabled").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isBadRequest());
    }

    @Test
    void create_sendsSetPasswordEmail_audits_andDuplicate409() throws Exception {
        String body = "{\"email\":\"new.person@example.com\",\"firstName\":\"New\",\"lastName\":\"Person\",\"role\":\"legal_role\"}";
        String res = mvc.perform(post("/api/admin/users").with(admin()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("new.person@example.com"))
                .andExpect(jsonPath("$.roles[0]").value("legal_role"))
                .andReturn().getResponse().getContentAsString();
        String id = new com.fasterxml.jackson.databind.ObjectMapper().readTree(res).get("id").asText();
        assertThat(kc.emailsSentTo()).contains(id);
        assertThat(auditCount(id, "USER_CREATED")).isEqualTo(1);
        mvc.perform(post("/api/admin/users").with(admin()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("A user with this email already exists"));
    }

    @Test
    void create_validation() throws Exception {
        String longName = "x".repeat(101);
        for (String body : List.of(
                "{\"email\":\"nope\",\"firstName\":\"A\",\"lastName\":\"B\",\"role\":\"sme_role\"}",
                "{\"email\":\"" + "a".repeat(250) + "@example.com\",\"firstName\":\"A\",\"lastName\":\"B\",\"role\":\"sme_role\"}",
                "{\"email\":\"ok@example.com\",\"firstName\":\"" + longName + "\",\"lastName\":\"B\",\"role\":\"sme_role\"}",
                "{\"email\":\"ok@example.com\",\"firstName\":\"\",\"lastName\":\"B\",\"role\":\"sme_role\"}",
                "{\"email\":\"ok@example.com\",\"firstName\":\"A\",\"lastName\":\"B\",\"role\":\"vendor_role\"}",
                "{\"email\":\"ok@example.com\",\"firstName\":\"A\",\"lastName\":\"B\",\"role\":\"nope\"}")) {
            mvc.perform(post("/api/admin/users").with(admin()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
    }
}
