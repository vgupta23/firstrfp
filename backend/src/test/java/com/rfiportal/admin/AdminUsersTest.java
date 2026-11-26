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

    static String uid(int n) { return String.format("00000000-0000-0000-0000-%012d", n); }
    static final String ID1 = uid(1);
    static final String ID2 = uid(2);
    static final String ID4 = uid(4);
    static final String ID5 = uid(5);
    static final String ID6 = uid(6);
    static final String ID7 = uid(7);
    static final String ID8 = uid(8);
    static final String ID9 = uid(9);
    static final String ID10 = uid(10);


    @Autowired FakeKeycloakAdminClient kc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuditService audit;
    @Autowired com.rfiportal.user.UserRepository users;

    @BeforeEach
    void reset() {
        kc.reset();
        kc.addUser(ID9, "me@example.com", "Me", "Admin", true, Set.of("admin_role"));
    }

    private RequestPostProcessor as(String sub, String role) {
        return jwt().jwt(j -> j.subject(sub)
                        .claim("email", sub + "@example.com")
                        .claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(Locale.ROOT)));
    }

    private RequestPostProcessor admin() { return as(ID9, "admin_role"); }

    private java.util.List<com.rfiportal.audit.AuditLog> entries(String sub, String action) {
        UUID id = UUID.nameUUIDFromBytes(sub.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return audit.history("USER", id).stream().filter(a -> a.getAction().equals(action)).toList();
    }

    private UUID adminUserId() {
        return users.findByKeycloakSub(ID9).orElseThrow().getId();
    }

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
        kc.addUser(ID1, "a@example.com", "A", "One", true, Set.of("sme_role"));
        kc.addUser(ID2, "v@example.com", "V", "Vendor", true, Set.of("vendor_role"));
        mvc.perform(get("/api/admin/users").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(ID1))
                .andExpect(jsonPath("$[0].email").value("a@example.com"))
                .andExpect(jsonPath("$[0].enabled").value(true))
                .andExpect(jsonPath("$[0].roles[0]").value("sme_role"));
    }

    @Test
    void pagination_bounds() throws Exception {
        for (int i = 0; i < 3; i++) {
            kc.addUser(uid(20 + i), "p" + i + "@example.com", "P", "N", true, Set.of("sme_role"));
        }
        mvc.perform(get("/api/admin/users").param("first", "1").param("max", "1").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(uid(20)));
        for (String[] bad : new String[][] {{"max", "101"}, {"max", "0"}, {"first", "-1"}}) {
            mvc.perform(get("/api/admin/users").param(bad[0], bad[1]).with(admin())).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/admin/users").param("max", "100").with(admin())).andExpect(status().isOk());
    }

    @Test
    void setRoles_callsKeycloakAdminClient_andAudits() throws Exception {
        kc.addUser(ID4, "r1@example.com", "R", "One", true, Set.of("sme_role"));
        mvc.perform(put("/api/admin/users/"+ID4+"/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"legal_role\",\"sme_role\"]}"))
                .andExpect(status().isOk());
        assertThat(kc.rolesOf(ID4)).containsExactlyInAnyOrder("legal_role", "sme_role");
        var e = entries(ID4, "USER_ROLES_CHANGED");
        assertThat(e).hasSize(1);
        assertThat(e.get(0).getActorId()).isEqualTo(adminUserId());
        assertThat(e.get(0).getEntityId()).isEqualTo(UUID.nameUUIDFromBytes(ID4.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString());
        assertThat(e.get(0).getDetail()).containsEntry("from", List.of("sme_role"))
                .containsEntry("to", List.of("legal_role", "sme_role"));
        assertThat(kc.loggedOut()).contains(ID4); // any role change ends the sessions
    }

    @Test
    void setRoles_rejections() throws Exception {
        kc.addUser(ID5, "r2@example.com", "R", "Two", true, Set.of("sme_role"));
        kc.addUser(ID6, "v2@example.com", "V", "Two", true, Set.of("vendor_role"));
        for (String body : List.of("{\"roles\":[\"vendor_role\"]}", "{\"roles\":[]}", "{\"roles\":[\"bogus\"]}",
                "{\"roles\":[\"sme_role\",\"vendor_role\"]}", "{}")) {
            mvc.perform(put("/api/admin/users/"+ID5+"/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(status().isBadRequest());
        }
        assertThat(kc.rolesOf(ID5)).containsExactly("sme_role");
        mvc.perform(put("/api/admin/users/"+ID6+"/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"roles\":[\"sme_role\"]}")).andExpect(status().isNotFound());
        mvc.perform(put("/api/admin/users/"+ID10+"/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"roles\":[\"sme_role\"]}")).andExpect(status().isNotFound());
        assertThat(kc.rolesOf(ID6)).containsExactly("vendor_role");
    }

    @Test
    void selfDemotion_409_butKeepingAdminAllowed() throws Exception {
        kc.addUser(ID1, "second@example.com", "S", "A", true, Set.of("admin_role"));
        mvc.perform(put("/api/admin/users/"+ID9+"/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\":[\"legal_role\"]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("You cannot remove your own admin role"));
        assertThat(kc.rolesOf(ID9)).containsExactly("admin_role");
        mvc.perform(put("/api/admin/users/"+ID9+"/roles").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"roles\":[\"admin_role\",\"legal_role\"]}")).andExpect(status().isOk());
    }

    @Test
    void disableSelf_409_disableOther_audits() throws Exception {
        kc.addUser(ID1, "second@example.com", "S", "A", true, Set.of("admin_role"));
        kc.addUser(ID7, "e1@example.com", "E", "One", true, Set.of("legal_role"));
        mvc.perform(put("/api/admin/users/"+ID9+"/enabled").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("You cannot disable your own account"));
        mvc.perform(put("/api/admin/users/"+ID7+"/enabled").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}")).andExpect(status().isOk());
        assertThat(kc.isEnabled(ID7)).isFalse();
        var e = entries(ID7, "USER_ENABLED_CHANGED");
        assertThat(e).hasSize(1);
        assertThat(e.get(0).getActorId()).isEqualTo(adminUserId());
        assertThat(e.get(0).getDetail()).containsEntry("from", true).containsEntry("to", false);
        assertThat(kc.loggedOut()).contains(ID7);
        kc.addUser(ID8, "v3@example.com", "V", "Three", true, Set.of("vendor_role"));
        mvc.perform(put("/api/admin/users/"+ID8+"/enabled").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}")).andExpect(status().isNotFound());
        mvc.perform(put("/api/admin/users/"+ID7+"/enabled").with(admin()).contentType(MediaType.APPLICATION_JSON)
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

    private static String json(String... roles) {
        return java.util.Arrays.stream(roles).map(r -> "\"" + r + "\"").collect(java.util.stream.Collectors.joining(",", "[", "]"));
    }

    private org.springframework.test.web.servlet.ResultActions setRoles(RequestPostProcessor who, String id, String... roles) throws Exception {
        return mvc.perform(put("/api/admin/users/" + id + "/roles").with(who).contentType(MediaType.APPLICATION_JSON)
                .content("{\"roles\":" + json(roles) + "}"));
    }

    private org.springframework.test.web.servlet.ResultActions setEnabled(RequestPostProcessor who, String id, boolean enabled) throws Exception {
        return mvc.perform(put("/api/admin/users/" + id + "/enabled").with(who).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":" + enabled + "}"));
    }

    @Test
    void lastAdmin_cannotBeDemotedOrDisabled() throws Exception {
        setRoles(admin(), ID9, "legal_role").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("At least one enabled administrator must remain"));
        setEnabled(admin(), ID9, false).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("At least one enabled administrator must remain"));
        assertThat(kc.rolesOf(ID9)).containsExactly("admin_role");
        assertThat(kc.isEnabled(ID9)).isTrue();
    }

    @Test
    void disabledAdmins_doNotCount() throws Exception {
        kc.addUser(ID1, "dis@example.com", "D", "A", false, Set.of("admin_role"));
        setRoles(admin(), ID9, "legal_role").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("At least one enabled administrator must remain"));
        setEnabled(admin(), ID9, false).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("At least one enabled administrator must remain"));
    }

    @Test
    void oneOfTwoEnabledAdmins_canBeDemotedAndDisabled() throws Exception {
        kc.addUser(ID1, "two@example.com", "T", "A", true, Set.of("admin_role"));
        kc.addUser(ID4, "three@example.com", "T", "B", true, Set.of("admin_role"));
        setRoles(admin(), ID1, "sme_role").andExpect(status().isOk());
        setEnabled(admin(), ID4, false).andExpect(status().isOk());
        assertThat(kc.loggedOut()).contains(ID1, ID4);
        // caller is now the only enabled admin again
        setRoles(admin(), ID9, "sme_role").andExpect(status().isConflict());
    }

    @Test
    void concurrentMutualDemotion_leavesExactlyOneAdmin() throws Exception {
        kc.reset();
        String a = uid(60);
        String b = uid(61);
        kc.addUser(a, "ca@example.com", "A", "A", true, Set.of("admin_role"));
        kc.addUser(b, "cb@example.com", "B", "B", true, Set.of("admin_role"));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.Callable<Integer> aDemotesB = () -> {
            start.await();
            return setRoles(as(a, "admin_role"), b, "sme_role").andReturn().getResponse().getStatus();
        };
        java.util.concurrent.Callable<Integer> bDemotesA = () -> {
            start.await();
            return setRoles(as(b, "admin_role"), a, "sme_role").andReturn().getResponse().getStatus();
        };
        var f1 = pool.submit(aDemotesB);
        var f2 = pool.submit(bDemotesA);
        start.countDown();
        int s1 = f1.get();
        int s2 = f2.get();
        pool.shutdown();
        assertThat(java.util.List.of(s1, s2)).containsAnyOf(200).doesNotContain(500);
        long admins = kc.listInternalUsers(0, 100).stream().filter(u -> u.enabled() && u.roles().contains("admin_role")).count();
        assertThat(admins).isEqualTo(1);
    }

    @Test
    void demotedAdmin_withStillValidToken_isRejected() throws Exception {
        kc.addUser(ID1, "x1@example.com", "X", "One", true, Set.of("sme_role"));
        kc.setInternalRoles(ID9, Set.of("legal_role")); // caller demoted in Keycloak, JWT still says admin
        setRoles(admin(), ID1, "legal_role").andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Your administrator access has been revoked"));
        setEnabled(admin(), ID1, false).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/users").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"n@example.com\",\"firstName\":\"N\",\"lastName\":\"N\",\"role\":\"sme_role\"}"))
                .andExpect(status().isForbidden());
        kc.setInternalRoles(ID9, Set.of("admin_role"));
        kc.setUserEnabled(ID9, false);
        setRoles(admin(), ID1, "legal_role").andExpect(status().isForbidden());
    }

    @Test
    void demoteAndDisable_logOutTheTarget_andLogoutFailureIsNotFatal() throws Exception {
        kc.addUser(ID1, "l1@example.com", "L", "One", true, Set.of("admin_role", "sme_role"));
        setRoles(admin(), ID1, "sme_role").andExpect(status().isOk());
        assertThat(kc.loggedOut()).contains(ID1);
        kc.reset();
        kc.addUser(ID9, "me@example.com", "Me", "Admin", true, Set.of("admin_role"));
        kc.addUser(ID1, "l1@example.com", "L", "One", true, Set.of("sme_role"));
        kc.setFailLogout(true);
        setEnabled(admin(), ID1, false).andExpect(status().isOk());
        assertThat(kc.isEnabled(ID1)).isFalse();
    }

    @Test
    void addingARole_alsoEndsTheTargetsSessions_noChangeDoesNot() throws Exception {
        kc.addUser(ID1, "l2@example.com", "L", "Two", true, Set.of("sme_role"));
        setRoles(admin(), ID1, "sme_role").andExpect(status().isOk());
        assertThat(kc.loggedOut()).doesNotContain(ID1);
        setRoles(admin(), ID1, "sme_role", "legal_role").andExpect(status().isOk());
        assertThat(kc.loggedOut()).contains(ID1);
    }

    @Test
    void create_withExistingVendorEmail_409() throws Exception {
        kc.addUser(ID2, "vendor@example.com", "V", "V", true, Set.of("vendor_role"));
        mvc.perform(post("/api/admin/users").with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"vendor@example.com\",\"firstName\":\"N\",\"lastName\":\"N\",\"role\":\"sme_role\"}"))
                .andExpect(status().isConflict());
        assertThat(kc.rolesOf(ID2)).containsExactly("vendor_role");
    }

    @Test
    void nonUuidPathId_400() throws Exception {
        setRoles(admin(), "not-a-uuid", "sme_role").andExpect(status().isBadRequest());
        setEnabled(admin(), "../x", false).andExpect(status().isBadRequest());
    }
}
