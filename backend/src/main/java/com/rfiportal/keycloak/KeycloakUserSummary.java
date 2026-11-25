package com.rfiportal.keycloak;

import java.util.Set;

/** A Keycloak user as shown in the admin UI; roles are the realm roles mapped directly to the user. */
public record KeycloakUserSummary(String id, String email, String firstName, String lastName, boolean enabled,
        Set<String> roles) {}
