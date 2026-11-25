package com.rfiportal.keycloak;

import java.util.Optional;

/** Operations on Keycloak users, performed with the backend service account. */
public interface KeycloakAdminClient {

    /**
     * Creates an enabled user (username = email) with VERIFY_EMAIL and UPDATE_PASSWORD pending and the vendor_role
     * realm role mapped; returns its id. Throws KeycloakUserExistsException on 409. If the role mapping fails the
     * user is deleted again and the failure is rethrown.
     */
    String createVendorUser(String email, String firstName, String lastName);

    /** Asks Keycloak to email the user a link to verify the address and set a password. */
    void sendSetPasswordEmail(String keycloakUserId);

    Optional<KeycloakUserInfo> findUserByEmail(String email);

    default Optional<String> findUserIdByEmail(String email) {
        return findUserByEmail(email).map(KeycloakUserInfo::id);
    }

    void deleteUser(String keycloakUserId);
}
