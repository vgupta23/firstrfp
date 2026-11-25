package com.rfiportal.keycloak;

import java.util.Optional;

/** Operations on Keycloak users, performed with the backend service account. */
public interface KeycloakAdminClient {

    /** Creates an enabled vendor_role user (username = email) with VERIFY_EMAIL and UPDATE_PASSWORD pending; returns its id. */
    String createVendorUser(String email, String firstName, String lastName);

    /** Asks Keycloak to email the user a link to verify the address and set a password. */
    void sendSetPasswordEmail(String keycloakUserId);

    Optional<String> findUserIdByEmail(String email);

    void deleteUser(String keycloakUserId);
}
