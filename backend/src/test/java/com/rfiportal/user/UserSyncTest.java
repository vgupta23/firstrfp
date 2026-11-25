package com.rfiportal.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rfiportal.AbstractIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;


class UserSyncTest extends AbstractIntegrationTest {

    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;

    private RequestPostProcessor token(String sub) {
        return jwt().jwt(j -> j.subject(sub).claim("email", sub + "@example.com")
                .claim("realm_access", Map.of("roles", List.of("sme_role"))));
    }

    private int count(String sub) {
        return jdbc.queryForObject("select count(*) from users where keycloak_sub = ?", Integer.class, sub);
    }

    @Test
    void firstRequest_createsUserRow() throws Exception {
        assertThat(count("sync-1")).isZero();
        mvc.perform(get("/api/me").with(token("sync-1"))).andExpect(status().isOk());
        assertThat(count("sync-1")).isEqualTo(1);
        assertThat(users.findByKeycloakSub("sync-1")).get()
                .extracting(UserAccount::getEmail).isEqualTo("sync-1@example.com");
    }

    @Test
    void secondRequest_doesNotDuplicate() throws Exception {
        mvc.perform(get("/api/me").with(token("sync-2"))).andExpect(status().isOk());
        mvc.perform(get("/api/me").with(token("sync-2"))).andExpect(status().isOk());
        assertThat(count("sync-2")).isEqualTo(1);
    }

    @Test
    void me_exposesLocalUserId() throws Exception {
        mvc.perform(get("/api/me").with(token("sync-3")))
                .andExpect(jsonPath("$.userId").isNotEmpty());
    }
}
