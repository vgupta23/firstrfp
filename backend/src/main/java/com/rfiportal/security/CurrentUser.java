package com.rfiportal.security;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

public record CurrentUser(UUID userId, String email, Set<String> roles) {

    public boolean has(String role) {
        return roles.contains(role);
    }

    /** Builds from the JWT; userId is null here, the argument resolver fills in the synced local id. */
    public static CurrentUser from(Authentication auth) {
        return from(auth, null);
    }

    public static CurrentUser from(Authentication auth, UUID userId) {
        if (!(auth instanceof JwtAuthenticationToken token)) {
            throw new IllegalStateException("No JWT authentication");
        }
        Jwt jwt = token.getToken();
        return new CurrentUser(userId, jwt.getClaimAsString("email"), Set.copyOf(realmRoles(jwt)));
    }

    static Collection<String> realmRoles(Jwt jwt) {
        Object realmAccess = jwt.getClaim("realm_access");
        if (!(realmAccess instanceof Map<?, ?> map) || !(map.get("roles") instanceof Collection<?> roles)) {
            return List.of();
        }
        return roles.stream().filter(java.util.Objects::nonNull).map(String::valueOf).toList();
    }
}
