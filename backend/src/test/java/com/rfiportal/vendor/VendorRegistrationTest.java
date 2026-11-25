package com.rfiportal.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.AbstractIntegrationTest;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.rfiportal.keycloak.KeycloakAdminClient;
import com.rfiportal.keycloak.KeycloakUserExistsException;
import com.rfiportal.keycloak.KeycloakUserInfo;
import com.rfiportal.security.RateLimiter;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;

class VendorRegistrationTest extends AbstractIntegrationTest {

    private static final String MINE = "%@acme.example.com";
    private static final String URL = "/api/public/vendor-registration";

    @MockitoBean KeycloakAdminClient keycloak;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired RateLimiter rateLimiter;
    @Autowired VendorRegistrationPersister persister;

    private ch.qos.logback.classic.Logger serviceLogger;
    private ListAppender<ILoggingEvent> appender;

    /** Captures the service's log events and detaches console output so expected errors do not clutter the build. */
    private List<ILoggingEvent> captureServiceLog() {
        serviceLogger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(VendorRegistrationService.class);
        appender = new ListAppender<>();
        appender.start();
        serviceLogger.addAppender(appender);
        serviceLogger.setAdditive(false);
        return appender.list;
    }

    @org.junit.jupiter.api.AfterEach
    void restoreLogger() {
        if (serviceLogger != null) {
            serviceLogger.detachAppender(appender);
            serviceLogger.setAdditive(true);
            serviceLogger = null;
        }
    }

    @BeforeEach
    void setUp() {
        reset(keycloak);
        rateLimiter.reset();
        // the database is shared with other test classes: only touch this class's rows
        jdbc.update("delete from vendor_owners where vendor_id in (select id from vendors where contact_email like ?)", MINE);
        jdbc.update("delete from vendors where contact_email like ?", MINE);
        jdbc.update("delete from users where email like ?", MINE);
        when(keycloak.findUserByEmail(anyString())).thenReturn(Optional.empty());
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenAnswer(i -> "kc-" + UUID.randomUUID());
    }

    /** A Keycloak user created long ago (older than orphan-min-age). */
    static KeycloakUserInfo oldInfo(String id, boolean verified, Set<String> actions, Set<String> roles) {
        return new KeycloakUserInfo(id, verified, actions, roles, java.time.Instant.now().minus(java.time.Duration.ofDays(30)));
    }

    static Map<String, Object> body(String email, String taxId) {
        Map<String, Object> addr = Map.of("line1", "1 Main St", "city", "Austin", "state", "TX",
                "postalCode", "78701", "country", "US");
        Map<String, Object> b = new HashMap<>();
        b.put("legalName", "Acme Widgets LLC");
        b.put("dba", "Acme");
        b.put("entityType", "LLC");
        b.put("taxId", taxId);
        b.put("duns", "123456789");
        b.put("yearEstablished", 2001);
        b.put("employeeRange", "11-50");
        b.put("naics", "332710");
        b.put("website", "https://acme.example.com");
        b.put("registeredAddress", addr);
        b.put("mailingAddress", addr);
        b.put("owners", List.of(
                Map.of("name", "Jane Doe", "title", "CEO", "ownershipPercent", 60),
                Map.of("name", "John Roe", "title", "CFO", "ownershipPercent", 40)));
        b.put("competentAuthority", new HashMap<>(Map.of("firstName", "Jane", "lastName", "Doe",
                "title", "CEO", "phone", "+1-512-555-0100", "email", email)));
        return b;
    }

    private MvcResult submit(Map<String, Object> b) throws Exception {
        return mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(b)))
                .andReturn();
    }

    private int count(String table) {
        String sql = switch (table) {
            case "vendor_owners" -> "select count(*) from vendor_owners o join vendors v on v.id = o.vendor_id where v.contact_email like ?";
            case "vendors" -> "select count(*) from vendors where contact_email like ?";
            default -> "select count(*) from users where email like ?";
        };
        return jdbc.queryForObject(sql, Integer.class, MINE);
    }

    @Test
    void validRegistration_returns202_createsVendorRegistered_andSendsSetPasswordEmail() throws Exception {
        when(keycloak.createVendorUser("jane@acme.example.com", "Jane", "Doe")).thenReturn("kc-1");
        MvcResult r = submit(body("jane@acme.example.com", "12-3456789"));
        assertThat(r.getResponse().getStatus()).isEqualTo(202);

        Map<String, Object> v = jdbc.queryForMap(
                "select v.status, v.company_name, v.contact_email, u.keycloak_sub, u.email "
                        + "from vendors v join users u on u.id = v.user_id where v.contact_email like ?", MINE);
        assertThat(v).containsEntry("status", "REGISTERED").containsEntry("company_name", "Acme Widgets LLC")
                .containsEntry("contact_email", "jane@acme.example.com").containsEntry("keycloak_sub", "kc-1")
                .containsEntry("email", "jane@acme.example.com");
        assertThat(count("vendor_owners")).isEqualTo(2);
        verify(keycloak, times(1)).sendSetPasswordEmail("kc-1");
    }

    @Test
    void existingEmail_returnsIdentical202_andCreatesNoSecondVendor() throws Exception {
        String first = submit(body("jane@acme.example.com", "12-3456789")).getResponse().getContentAsString();
        // same email, different tax id (and again via keycloak-only knowledge)
        MvcResult second = submit(body("JANE@acme.example.com", "98-7654321"));
        assertThat(second.getResponse().getStatus()).isEqualTo(202);
        assertThat(second.getResponse().getContentAsString()).isEqualTo(first);
        assertThat(count("vendors")).isEqualTo(1);

        // exists in Keycloak, fully activated, no local rows: nothing is created, deleted or sent
        when(keycloak.findUserByEmail("kc.only@acme.example.com"))
                .thenReturn(Optional.of(oldInfo("kc-existing", true, Set.of(), Set.of("vendor_role"))));
        MvcResult third = submit(body("kc.only@acme.example.com", "55-5555555"));
        assertThat(third.getResponse().getStatus()).isEqualTo(202);
        assertThat(third.getResponse().getContentAsString()).isEqualTo(first);
        assertThat(count("vendors")).isEqualTo(1);
        verify(keycloak, times(1)).createVendorUser(anyString(), anyString(), anyString());
        verify(keycloak, times(1)).sendSetPasswordEmail(anyString());
        verify(keycloak, never()).deleteUser(anyString());
    }

    @Test
    void existingTaxIdWithNewEmail_returnsIdentical202_andCreatesNoAccount() throws Exception {
        String first = submit(body("jane@acme.example.com", "12-3456789")).getResponse().getContentAsString();
        MvcResult second = submit(body("other@acme.example.com", "12 3456789"));
        assertThat(second.getResponse().getStatus()).isEqualTo(202);
        assertThat(second.getResponse().getContentAsString()).isEqualTo(first);
        assertThat(count("vendors")).isEqualTo(1);
        assertThat(count("users")).isEqualTo(1);
        verify(keycloak, times(1)).createVendorUser(anyString(), anyString(), anyString());
        verify(keycloak, times(1)).sendSetPasswordEmail(anyString());
    }

    @Test
    void missingCompetentAuthority_400() throws Exception {
        Map<String, Object> b = body("jane@acme.example.com", "12-3456789");
        b.remove("competentAuthority");
        assertThat(submit(b).getResponse().getStatus()).isEqualTo(400);
        @SuppressWarnings("unchecked")
        Map<String, Object> ca = (Map<String, Object>) body("jane@acme.example.com", "12-3456789").get("competentAuthority");
        ca.remove("phone");
        Map<String, Object> b2 = body("jane@acme.example.com", "12-3456789");
        b2.put("competentAuthority", ca);
        assertThat(submit(b2).getResponse().getStatus()).isEqualTo(400);
        assertThat(count("vendors")).isZero();
        verify(keycloak, never()).createVendorUser(anyString(), anyString(), anyString());
    }

    @Test
    void invalidEmail_400() throws Exception {
        assertThat(submit(body("not-an-email", "12-3456789")).getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void missingLegalName_400() throws Exception {
        Map<String, Object> b = body("jane@acme.example.com", "12-3456789");
        b.put("legalName", " ");
        assertThat(submit(b).getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void invalidEntityType_400() throws Exception {
        Map<String, Object> b = body("jane@acme.example.com", "12-3456789");
        b.put("entityType", "NONPROFIT");
        assertThat(submit(b).getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void ownershipOver100_400() throws Exception {
        Map<String, Object> b = body("jane@acme.example.com", "12-3456789");
        b.put("owners", List.of(
                Map.of("name", "A", "title", "CEO", "ownershipPercent", 70),
                Map.of("name", "B", "title", "CFO", "ownershipPercent", 40)));
        assertThat(submit(b).getResponse().getStatus()).isEqualTo(400);
        b.put("owners", List.of(Map.of("name", "A", "title", "CEO", "ownershipPercent", 101)));
        assertThat(submit(b).getResponse().getStatus()).isEqualTo(400);
        b.put("owners", List.of());
        assertThat(submit(b).getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void moreThanTenOwners_400() throws Exception {
        Map<String, Object> b = body("jane@acme.example.com", "12-3456789");
        List<Map<String, Object>> owners = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            owners.add(Map.of("name", "O" + i, "title", "Partner", "ownershipPercent", 5));
        }
        b.put("owners", owners);
        assertThat(submit(b).getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void tooLongField_400() throws Exception {
        Map<String, Object> b = body("jane@acme.example.com", "12-3456789");
        b.put("legalName", "x".repeat(300));
        assertThat(submit(b).getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void sixthRequestFromSameIpWithinHour_429() throws Exception {
        for (int i = 0; i < 5; i++) {
            assertThat(submit(body("u" + i + "@acme.example.com", "11-000000" + i)).getResponse().getStatus())
                    .isEqualTo(202);
        }
        assertThat(submit(body("u9@acme.example.com", "11-0000009")).getResponse().getStatus()).isEqualTo(429);
        assertThat(count("vendors")).isEqualTo(5);
    }

    @Test
    void taxId_isEncryptedInDb_andResponseShowsLast4Only() throws Exception {
        MvcResult r = submit(body("jane@acme.example.com", "12-3456789"));
        assertThat(r.getResponse().getContentAsString()).doesNotContain("3456789").doesNotContain("12-3456789");
        Map<String, Object> row = jdbc.queryForMap("select tax_id_enc, tax_id_hash, tax_id_last4 from vendors where contact_email like ?", MINE);
        assertThat(row.get("tax_id_enc").toString()).doesNotContain("3456789");
        assertThat(row.get("tax_id_hash").toString()).doesNotContain("3456789");
        assertThat(row.get("tax_id_last4")).isEqualTo("6789");
    }

    @Test
    void keycloakFailure_leavesNoRows_sendsNoEmail_logsError_andStillReturnsConstant202() throws Exception {
        String ok = submit(body("first@acme.example.com", "11-1111111")).getResponse().getContentAsString();
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenThrow(new IllegalStateException("kc down"));
        List<ILoggingEvent> logged = captureServiceLog();
        MvcResult r = submit(body("jane@acme.example.com", "12-3456789"));
        assertThat(r.getResponse().getStatus()).isEqualTo(202);
        assertThat(r.getResponse().getContentAsString()).isEqualTo(ok);
        assertThat(jdbc.queryForObject("select count(*) from vendors where contact_email = 'jane@acme.example.com'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from users where email = 'jane@acme.example.com'", Integer.class)).isZero();
        verify(keycloak, times(1)).sendSetPasswordEmail(anyString());
        assertThat(logged).anyMatch(e -> e.getLevel() == Level.ERROR);
        assertThat(logged).noneMatch(e -> e.getFormattedMessage().contains("3456789"));
    }

    @Test
    void dbFailure_deletesKeycloakUser_sendsNoEmail_logsError_andReturnsConstant202() throws Exception {
        // a pre-existing local user already holds this keycloak sub -> unique violation on insert
        jdbc.update("insert into users (id, keycloak_sub, email) values (?, 'kc-clash', 'someone@acme.example.com')",
                UUID.randomUUID());
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenReturn("kc-clash");
        List<ILoggingEvent> logged = captureServiceLog();
        MvcResult r = submit(body("jane@acme.example.com", "12-3456789"));
        assertThat(r.getResponse().getStatus()).isEqualTo(202);
        verify(keycloak).deleteUser("kc-clash");
        verify(keycloak, never()).sendSetPasswordEmail(any());
        assertThat(count("vendors")).isZero();
        assertThat(logged).anyMatch(e -> e.getLevel() == Level.ERROR);
    }

    @Test
    void keycloakConflictOnCreate_isTreatedAsDuplicate_constant202() throws Exception {
        when(keycloak.createVendorUser(anyString(), anyString(), anyString()))
                .thenThrow(new KeycloakUserExistsException("409", null));
        MvcResult r = submit(body("jane@acme.example.com", "12-3456789"));
        assertThat(r.getResponse().getStatus()).isEqualTo(202);
        assertThat(count("vendors")).isZero();
        verify(keycloak, never()).sendSetPasswordEmail(any());
    }

    @Test
    void vendorInsertFailure_rollsBackTheUserRow() {
        VendorRegistrationRequest ok = mapper.convertValue(body("rollback@acme.example.com", "77-7777777"),
                VendorRegistrationRequest.class);
        // bypass validation: an ownership percent the table's CHECK constraint rejects
        VendorRegistrationRequest broken = new VendorRegistrationRequest(ok.legalName(), ok.dba(), ok.entityType(),
                ok.taxId(), ok.duns(), ok.yearEstablished(), ok.employeeRange(), ok.naics(), ok.website(),
                ok.registeredAddress(), ok.mailingAddress(),
                List.of(new VendorRegistrationRequest.OwnerInput("X", "CEO", new java.math.BigDecimal("150"))),
                ok.competentAuthority());
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> persister.persist("kc-rollback", "rollback@acme.example.com", broken));
        assertThat(jdbc.queryForObject("select count(*) from users where email = 'rollback@acme.example.com'", Integer.class))
                .isZero();
    }

    @Test
    void existingLocalAccountNeverActivated_resendsSetPasswordEmail() throws Exception {
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenReturn("kc-1");
        String first = submit(body("jane@acme.example.com", "12-3456789")).getResponse().getContentAsString();
        when(keycloak.findUserByEmail("jane@acme.example.com")).thenReturn(Optional.of(
                oldInfo("kc-1", false, Set.of("UPDATE_PASSWORD", "VERIFY_EMAIL"), Set.of("vendor_role"))));
        MvcResult again = submit(body("jane@acme.example.com", "99-9999999"));
        assertThat(again.getResponse().getStatus()).isEqualTo(202);
        assertThat(again.getResponse().getContentAsString()).isEqualTo(first);
        verify(keycloak, times(2)).sendSetPasswordEmail("kc-1");
        verify(keycloak, times(1)).createVendorUser(anyString(), anyString(), anyString());
        assertThat(count("vendors")).isEqualTo(1);
    }

    @Test
    void existingLocalAccountAlreadyActivated_sendsNothing() throws Exception {
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenReturn("kc-1");
        submit(body("jane@acme.example.com", "12-3456789"));
        when(keycloak.findUserByEmail("jane@acme.example.com"))
                .thenReturn(Optional.of(oldInfo("kc-1", true, Set.of(), Set.of("vendor_role"))));
        assertThat(submit(body("jane@acme.example.com", "99-9999999")).getResponse().getStatus()).isEqualTo(202);
        verify(keycloak, times(1)).sendSetPasswordEmail(anyString());
    }

    @Test
    void orphanedNeverActivatedKeycloakVendor_isDeleted_andRegistrationProceeds() throws Exception {
        when(keycloak.findUserByEmail("jane@acme.example.com")).thenReturn(Optional.of(
                oldInfo("kc-orphan", false, Set.of("VERIFY_EMAIL", "UPDATE_PASSWORD"), Set.of("vendor_role"))));
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenReturn("kc-new");
        assertThat(submit(body("jane@acme.example.com", "12-3456789")).getResponse().getStatus()).isEqualTo(202);
        verify(keycloak).deleteUser("kc-orphan");
        verify(keycloak).sendSetPasswordEmail("kc-new");
        assertThat(count("vendors")).isEqualTo(1);
    }

    @Test
    void youngOrphan_isNotDeleted() throws Exception {
        when(keycloak.findUserByEmail("jane@acme.example.com")).thenReturn(Optional.of(new KeycloakUserInfo(
                "kc-young", false, Set.of("VERIFY_EMAIL", "UPDATE_PASSWORD"), Set.of("vendor_role"),
                java.time.Instant.now().minus(java.time.Duration.ofHours(2)))));
        assertThat(submit(body("jane@acme.example.com", "12-3456789")).getResponse().getStatus()).isEqualTo(202);
        verify(keycloak, never()).deleteUser(anyString());
        verify(keycloak, never()).createVendorUser(anyString(), anyString(), anyString());
        verify(keycloak, never()).sendSetPasswordEmail(anyString());
        assertThat(count("vendors")).isZero();
    }

    @Test
    void orphanWithLocalUserRowByKeycloakSub_butDifferentEmail_isNotDeleted() throws Exception {
        jdbc.update("insert into users (id, keycloak_sub, email) values (?, 'kc-changed', 'old.address@acme.example.com')",
                UUID.randomUUID());
        when(keycloak.findUserByEmail("jane@acme.example.com")).thenReturn(Optional.of(
                oldInfo("kc-changed", false, Set.of("VERIFY_EMAIL"), Set.of("vendor_role"))));
        assertThat(submit(body("jane@acme.example.com", "12-3456789")).getResponse().getStatus()).isEqualTo(202);
        verify(keycloak, never()).deleteUser(anyString());
        verify(keycloak, never()).createVendorUser(anyString(), anyString(), anyString());
        assertThat(count("vendors")).isZero();
    }

    @Test
    void orphanedKeycloakUserWithOtherRoles_isNeverDeleted() throws Exception {
        when(keycloak.findUserByEmail("jane@acme.example.com")).thenReturn(Optional.of(
                oldInfo("kc-sme", false, Set.of("UPDATE_PASSWORD"), Set.of("sme_role"))));
        assertThat(submit(body("jane@acme.example.com", "12-3456789")).getResponse().getStatus()).isEqualTo(202);
        verify(keycloak, never()).deleteUser(anyString());
        verify(keycloak, never()).createVendorUser(anyString(), anyString(), anyString());
        assertThat(count("vendors")).isZero();
    }

    @Test
    void taxIdWithTooFewAlphanumerics_400() throws Exception {
        assertThat(submit(body("jane@acme.example.com", "1-2-3")).getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void invalidRequest_400_doesNotEchoTaxId() throws Exception {
        MvcResult r = submit(body("not-an-email", "12-3456789"));
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentAsString()).doesNotContain("3456789");
    }

    @Test
    void rateLimit_variantsOfThePath_cannotBypassTheLimit() throws Exception {
        for (String variant : List.of("/api/public/vendor%2Dregistration", "/api/public/vendor-registration/",
                "/api/public/vendor-registration;jsessionid=abc", "/api/public/vendor-registration;x=1/")) {
            rateLimiter.reset();
            jdbc.update("delete from vendor_owners where vendor_id in (select id from vendors where contact_email like ?)", MINE);
            jdbc.update("delete from vendors where contact_email like ?", MINE);
            jdbc.update("delete from users where email like ?", MINE);
            for (int i = 0; i < 5; i++) {
                assertThat(submit(body("v" + i + "@acme.example.com", "21-100000" + i)).getResponse().getStatus())
                        .isEqualTo(202);
            }
            int status = mvc.perform(post(URI.create(variant)).contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(body("variant@acme.example.com", "31-3333333"))))
                    .andReturn().getResponse().getStatus();
            // either rate limited, or never routed to the controller; never a successful registration
            assertThat(status).as(variant).isNotEqualTo(202);
            assertThat(count("vendors")).as(variant).isEqualTo(5);
        }
    }

    @Test
    void rateLimit_variantThatReachesTheController_isCountedAgainstTheSameBudget() throws Exception {
        rateLimiter.reset();
        for (int i = 0; i < 4; i++) {
            submit(body("c" + i + "@acme.example.com", "41-000000" + i));
        }
        int viaVariant = mvc.perform(post(URI.create("/api/public/vendor-registration;jsessionid=abc"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body("p@acme.example.com", "42-0000000"))))
                .andReturn().getResponse().getStatus();
        int canonical = submit(body("last@acme.example.com", "43-3333333")).getResponse().getStatus();
        if (viaVariant == 202) {
            assertThat(canonical).as("variant was routed, so it consumed the 5th slot").isEqualTo(429);
        }
    }

    @Test
    void getOnRegistrationPath_isNotPublic() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(URL))
                .andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/public/other"))
                .andExpect(status().isUnauthorized());
    }
}
