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
import com.rfiportal.keycloak.KeycloakAdminClient;
import com.rfiportal.security.RateLimiter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    @BeforeEach
    void setUp() {
        reset(keycloak);
        rateLimiter.reset();
        // the database is shared with other test classes: only touch this class's rows
        jdbc.update("delete from vendor_owners where vendor_id in (select id from vendors where contact_email like ?)", MINE);
        jdbc.update("delete from vendors where contact_email like ?", MINE);
        jdbc.update("delete from users where email like ?", MINE);
        when(keycloak.findUserIdByEmail(anyString())).thenReturn(Optional.empty());
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenAnswer(i -> "kc-" + UUID.randomUUID());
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

        when(keycloak.findUserIdByEmail("kc.only@acme.example.com")).thenReturn(Optional.of("kc-existing"));
        MvcResult third = submit(body("kc.only@acme.example.com", "55-5555555"));
        assertThat(third.getResponse().getStatus()).isEqualTo(202);
        assertThat(third.getResponse().getContentAsString()).isEqualTo(first);
        assertThat(count("vendors")).isEqualTo(1);
        verify(keycloak, times(1)).createVendorUser(anyString(), anyString(), anyString());
        verify(keycloak, times(1)).sendSetPasswordEmail(anyString());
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
    void keycloakFailure_rollsBackVendorRow_returns503() throws Exception {
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenThrow(new IllegalStateException("kc down"));
        MvcResult r = submit(body("jane@acme.example.com", "12-3456789"));
        assertThat(r.getResponse().getStatus()).isEqualTo(503);
        assertThat(count("vendors")).isZero();
        assertThat(count("users")).isZero();
        verify(keycloak, never()).sendSetPasswordEmail(anyString());
    }

    @Test
    void dbFailure_deletesKeycloakUser_returns503_andSendsNoEmail() throws Exception {
        // a pre-existing local user already holds this keycloak sub -> unique violation on insert
        jdbc.update("insert into users (id, keycloak_sub, email) values (?, 'kc-clash', 'someone@acme.example.com')",
                UUID.randomUUID());
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenReturn("kc-clash");
        MvcResult r = submit(body("jane@acme.example.com", "12-3456789"));
        assertThat(r.getResponse().getStatus()).isEqualTo(503);
        verify(keycloak).deleteUser("kc-clash");
        verify(keycloak, never()).sendSetPasswordEmail(any());
        assertThat(count("vendors")).isZero();
    }

    @Test
    void getOnRegistrationPath_isNotPublic() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(URL))
                .andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/public/other"))
                .andExpect(status().isUnauthorized());
    }
}
