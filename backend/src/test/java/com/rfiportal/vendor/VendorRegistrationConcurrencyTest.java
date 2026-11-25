package com.rfiportal.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.AbstractIntegrationTest;
import com.rfiportal.keycloak.KeycloakAdminClient;
import com.rfiportal.keycloak.KeycloakUserInfo;
import com.rfiportal.security.RateLimiter;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@TestPropertySource(properties = {"rfi.registration.async=true", "rfi.registration.pool-size=4",
        "rfi.registration.orphan-min-age=0s"})
class VendorRegistrationConcurrencyTest extends AbstractIntegrationTest {

    private static final String MINE = "%@conc.acme.example.com";

    @MockitoBean KeycloakAdminClient keycloak;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired RateLimiter rateLimiter;

    @BeforeEach
    void setUp() {
        reset(keycloak);
        rateLimiter.reset();
        jdbc.update("delete from vendor_owners where vendor_id in (select id from vendors where contact_email like ?)", MINE);
        jdbc.update("delete from vendors where contact_email like ?", MINE);
        jdbc.update("delete from users where email like ?", MINE);
    }

    @Test
    void concurrentDoubleSubmitOfSameEmail_createsOneKeycloakUser_oneVendor_oneEmail_deletesNothing() throws Exception {
        // stateful fake Keycloak; orphan-min-age is 0 so only the per-email lock protects the fresh user from B
        AtomicReference<KeycloakUserInfo> kcUser = new AtomicReference<>();
        when(keycloak.findUserByEmail(anyString())).thenAnswer(i -> Optional.ofNullable(kcUser.get()));
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenAnswer(i -> {
            Thread.sleep(300); // widen the race window
            kcUser.set(new KeycloakUserInfo("kc-conc-1", false, Set.of("VERIFY_EMAIL", "UPDATE_PASSWORD"),
                    Set.of("vendor_role"), Instant.now()));
            return "kc-conc-1";
        });
        for (String taxId : new String[] {"61-1111111", "62-2222222"}) {
            int status = mvc.perform(post("/api/public/vendor-registration").contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(VendorRegistrationTest.body("dup@conc.acme.example.com", taxId))))
                    .andReturn().getResponse().getStatus();
            assertThat(status).isEqualTo(202);
        }
        await().atMost(Duration.ofSeconds(10)).until(() -> jdbc.queryForObject(
                "select count(*) from vendors where contact_email like ?", Integer.class, MINE) == 1);
        Thread.sleep(800); // let the second worker finish too
        verify(keycloak, times(1)).createVendorUser(anyString(), anyString(), anyString());
        verify(keycloak, times(1)).sendSetPasswordEmail("kc-conc-1");
        verify(keycloak, never()).deleteUser(anyString());
        assertThat(jdbc.queryForObject("select count(*) from vendors where contact_email like ?", Integer.class, MINE))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from users where email like ? and keycloak_sub = 'kc-conc-1'",
                Integer.class, MINE)).isEqualTo(1);
    }
}
