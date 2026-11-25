package com.rfiportal.keycloak;

import java.time.Instant;
import java.util.Set;

/** createdAt: Keycloak createdTimestamp (now when Keycloak did not report one, i.e. treated as brand new).
 * roles: realm role names mapped directly to the user (default-roles-* composites excluded). */
public record KeycloakUserInfo(String id, boolean emailVerified, Set<String> requiredActions, Set<String> roles,
        Instant createdAt) {

    public boolean hasPendingActions() {
        return requiredActions.contains("UPDATE_PASSWORD") || requiredActions.contains("VERIFY_EMAIL");
    }

    public boolean isVendorOnly() {
        return roles.size() == 1 && roles.contains("vendor_role");
    }
}
