package com.rfiportal.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rfiportal.AbstractIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SecurityTest extends AbstractIntegrationTest {

    @Test
    void noToken_returns401() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void unauthenticatedNonHealthPath_returns401() throws Exception {
        mvc.perform(get("/some/other/path")).andExpect(status().isUnauthorized());
    }

    @Test
    void tokenWithSmeRole_returnsRolesAndEmail() throws Exception {
        mvc.perform(get("/api/me").with(jwt().jwt(j -> j
                        .subject("sub-sme-1")
                        .claim("email", "sme@example.com")
                        .claim("realm_access", Map.of("roles", List.of("sme_role"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("sme@example.com"))
                .andExpect(jsonPath("$.roles[0]").value("sme_role"));
    }

    private org.springframework.test.web.servlet.ResultActions meWith(Object realmAccess) throws Exception {
        return mvc.perform(get("/api/me").with(jwt().jwt(j -> {
            j.subject("sub-odd").claim("email", "odd@example.com");
            if (realmAccess != null) {
                j.claim("realm_access", realmAccess);
            }
        })));
    }

    @Test
    void missingRealmAccess_returnsNoRoles() throws Exception {
        meWith(null).andExpect(status().isOk()).andExpect(jsonPath("$.roles").isEmpty());
    }

    @Test
    void nonMapRealmAccess_returnsNoRoles() throws Exception {
        meWith("sme_role").andExpect(status().isOk()).andExpect(jsonPath("$.roles").isEmpty());
    }

    @Test
    void rolesNotCollection_returnsNoRoles() throws Exception {
        meWith(Map.of("roles", "sme_role")).andExpect(status().isOk()).andExpect(jsonPath("$.roles").isEmpty());
    }
}
