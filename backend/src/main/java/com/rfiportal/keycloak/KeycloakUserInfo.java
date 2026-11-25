package com.rfiportal.keycloak;

import java.util.Set;

/** roles: realm role names mapped directly to the user (default-roles-* composites excluded). */
public record KeycloakUserInfo(String id, boolean emailVerified, Set<String> requiredActions, Set<String> roles) {

    public boolean hasPendingActions() {
        return requiredActions.contains("UPDATE_PASSWORD") || requiredActions.contains("VERIFY_EMAIL");
    }

    public boolean isVendorOnly() {
        return roles.size() == 1 && roles.contains("vendor_role");
    }
}
