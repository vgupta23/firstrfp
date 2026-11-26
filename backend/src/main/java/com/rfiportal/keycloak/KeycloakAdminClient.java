package com.rfiportal.keycloak;

import java.util.List;
import java.util.Optional;
import java.util.Set;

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

    /**
     * Emails of all enabled users holding the given realm role (roles live only in Keycloak); blanks are skipped.
     * Note: the Keycloak endpoint returns only users the role is directly assigned to (not via groups or composites).
     */
    List<String> findEmailsByRole(String role);

    /**
     * Creates an enabled internal user (username = email) with VERIFY_EMAIL, UPDATE_PASSWORD and CONFIGURE_TOTP
     * (authenticator enrolment, required by the realm for internal roles) pending and the given internal realm role mapped; returns its id. Throws KeycloakUserExistsException on 409. Does not send
     * the email (call sendSetPasswordEmail). If the role mapping fails the user is deleted again.
     */
    String createInternalUser(String email, String firstName, String lastName, String role);

    /**
     * Users holding at least one of sme_role, legal_role, admin_role and not vendor_role, ordered by email, then
     * sliced by first/max.
     */
    List<KeycloakUserSummary> listInternalUsers(int first, int max);

    /** One user by id (any roles), empty when it does not exist. */
    Optional<KeycloakUserSummary> findUserById(String keycloakUserId);

    /** Makes the user's internal roles (sme/legal/admin) exactly the given set; other roles are untouched. */
    void setInternalRoles(String keycloakUserId, Set<String> roles);

    void setUserEnabled(String keycloakUserId, boolean enabled);

    /** Ends all of the user's Keycloak sessions (POST users/{id}/logout). */
    void logoutUser(String keycloakUserId);
}
