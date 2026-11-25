package com.rfiportal.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.AbstractIntegrationTest;
import com.rfiportal.keycloak.KeycloakAdminClient;
import com.rfiportal.security.RateLimiter;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@TestPropertySource(properties = {"rfi.registration.async=true", "rfi.registration.pool-size=1",
        "rfi.registration.queue-capacity=1",
        "logging.level.com.rfiportal.vendor.VendorRegistrationController=OFF"})
class VendorRegistrationAsyncTest extends AbstractIntegrationTest {

    @MockitoBean KeycloakAdminClient keycloak;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired RateLimiter rateLimiter;

    private static final String MINE = "%@async.acme.example.com";

    @BeforeEach
    void setUp() {
        reset(keycloak);
        rateLimiter.reset();
        jdbc.update("delete from vendor_owners where vendor_id in (select id from vendors where contact_email like ?)", MINE);
        jdbc.update("delete from vendors where contact_email like ?", MINE);
        jdbc.update("delete from users where email like ?", MINE);
        when(keycloak.findUserByEmail(anyString())).thenReturn(Optional.empty());
    }

    private int submit(String email, String taxId) throws Exception {
        return mvc.perform(post("/api/public/vendor-registration").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(VendorRegistrationTest.body(email, taxId))))
                .andReturn().getResponse().getStatus();
    }

    private int vendorCount() {
        return jdbc.queryForObject("select count(*) from vendors where contact_email like ?", Integer.class, MINE);
    }

    @Test
    void registrationWorkHappensOffTheRequestThread_andFullQueueGives503() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        when(keycloak.createVendorUser(anyString(), anyString(), anyString())).thenAnswer(i -> {
            release.await();
            return "kc-" + i.getArgument(0);
        });
        assertThat(submit("a@async.acme.example.com", "51-1111111")).isEqualTo(202);
        verify(keycloak, timeout(5000)).createVendorUser(anyString(), anyString(), anyString()); // worker is busy
        assertThat(vendorCount()).isZero(); // 202 returned before any work finished
        assertThat(submit("b@async.acme.example.com", "52-2222222")).isEqualTo(202); // queued
        assertThat(submit("c@async.acme.example.com", "53-3333333")).isEqualTo(503); // queue full
        release.countDown();
        await().atMost(Duration.ofSeconds(10)).until(() -> vendorCount() == 2);
        verify(keycloak, timeout(5000).times(2)).sendSetPasswordEmail(anyString());
    }
}
