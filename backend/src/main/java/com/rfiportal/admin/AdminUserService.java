package com.rfiportal.admin;

import com.rfiportal.audit.AuditService;
import com.rfiportal.keycloak.KeycloakAdminClient;
import com.rfiportal.keycloak.KeycloakUserExistsException;
import com.rfiportal.keycloak.KeycloakUserSummary;
import com.rfiportal.security.CurrentUser;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Manages internal (sme/legal/admin) users through Keycloak. Vendor users are never visible or editable here. */
@Service
public class AdminUserService {

    static final Set<String> INTERNAL_ROLES = Set.of("sme_role", "legal_role", "admin_role");
    private static final Logger log = LoggerFactory.getLogger(AdminUserService.class);

    private final KeycloakAdminClient keycloak;
    private final AuditService audit;

    /** Constant key of the Postgres advisory lock that serialises admin mutations across instances. */
    private static final long ADMIN_MUTATION_LOCK = 7_154_001L;
    private static final String LAST_ADMIN = "At least one enabled administrator must remain";

    private final JdbcTemplate jdbc;

    public AdminUserService(KeycloakAdminClient keycloak, AuditService audit, JdbcTemplate jdbc) {
        this.keycloak = keycloak;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** Takes a transaction-scoped Postgres advisory lock: check-and-write of admin mutations runs one at a time. */
    private void lockAdminMutations() {
        jdbc.queryForList("select pg_advisory_xact_lock(?)", ADMIN_MUTATION_LOCK);
    }

    /** A demoted or disabled admin's access token stays valid for minutes, so the caller's live state is checked. */
    private void requireLiveAdmin(String adminSub) {
        KeycloakUserSummary caller;
        try {
            caller = keycloak.findUserById(adminSub).orElse(null);
        } catch (RuntimeException e) {
            log.error("Keycloak findUserById failed for caller {}", adminSub, e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The identity provider is unavailable");
        }
        if (caller == null || !caller.enabled() || !caller.roles().contains("admin_role")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Your administrator access has been revoked");
        }
    }

    private void requireOtherEnabledAdmin(String excludedId) {
        boolean other;
        try {
            other = keycloak.listInternalUsers(0, Integer.MAX_VALUE).stream()
                    .anyMatch(u -> !u.id().equals(excludedId) && u.enabled() && u.roles().contains("admin_role"));
        } catch (RuntimeException e) {
            log.error("Keycloak listInternalUsers failed", e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The identity provider is unavailable");
        }
        if (!other) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, LAST_ADMIN);
        }
    }

    private void endSessions(String id) {
        try {
            keycloak.logoutUser(id);
        } catch (RuntimeException e) {
            log.warn("Could not end Keycloak sessions of {}", id, e);
        }
    }

    public List<KeycloakUserSummary> list(int first, int max) {
        if (first < 0 || max < 1 || max > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "first must be >= 0 and max between 1 and 100");
        }
        return keycloak.listInternalUsers(first, max);
    }

    @Transactional
    public KeycloakUserSummary create(CurrentUser admin, String adminSub, String email, String firstName, String lastName, String role) {
        requireRoles(Set.of(role));
        lockAdminMutations();
        requireLiveAdmin(adminSub);
        String id;
        try {
            id = keycloak.createInternalUser(email.strip(), firstName.strip(), lastName.strip(), role);
        } catch (KeycloakUserExistsException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A user with this email already exists");
        } catch (RuntimeException e) {
            log.error("Keycloak createInternalUser failed", e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The identity provider is unavailable");
        }
        try {
            keycloak.sendSetPasswordEmail(id);
        } catch (RuntimeException e) {
            log.error("Keycloak sendSetPasswordEmail failed for new internal user {}", id, e);
            try {
                keycloak.deleteUser(id);
            } catch (RuntimeException cleanup) {
                log.error("Could not delete Keycloak user {} after email failure", id, cleanup);
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "The user could not be created because the set-password email could not be sent");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("email", email.strip());
        detail.put("role", role);
        audit.record("USER", entityId(id), "USER_CREATED", admin.userId(), detail);
        return new KeycloakUserSummary(id, email.strip(), firstName.strip(), lastName.strip(), true, Set.of(role));
    }

    @Transactional
    public KeycloakUserSummary setRoles(CurrentUser admin, String adminSub, String id, Set<String> roles) {
        requireRoles(roles);
        lockAdminMutations();
        requireLiveAdmin(adminSub);
        KeycloakUserSummary user = requireInternal(id);
        boolean removesAdmin = user.roles().contains("admin_role") && !roles.contains("admin_role");
        if (removesAdmin && user.enabled()) {
            requireOtherEnabledAdmin(id);
        }
        if (id.equals(adminSub) && !roles.contains("admin_role")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You cannot remove your own admin role");
        }
        try {
            keycloak.setInternalRoles(id, roles);
        } catch (RuntimeException e) {
            log.error("Keycloak setInternalRoles failed for {}", id, e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The identity provider is unavailable");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("from", new TreeSet<>(user.roles()));
        detail.put("to", new TreeSet<>(roles));
        audit.record("USER", entityId(id), "USER_ROLES_CHANGED", admin.userId(), detail);
        if (!new TreeSet<>(roles).equals(user.roles().stream()
                .filter(r -> Set.of("sme_role", "legal_role", "admin_role").contains(r))
                .collect(java.util.stream.Collectors.toCollection(TreeSet::new)))) {
            endSessions(id); // any change: the SSO session's tokens must not outlive the old role set
        }
        return new KeycloakUserSummary(id, user.email(), user.firstName(), user.lastName(), user.enabled(),
                new TreeSet<>(roles));
    }

    @Transactional
    public KeycloakUserSummary setEnabled(CurrentUser admin, String adminSub, String id, boolean enabled) {
        lockAdminMutations();
        requireLiveAdmin(adminSub);
        KeycloakUserSummary user = requireInternal(id);
        if (!enabled && user.enabled() && user.roles().contains("admin_role")) {
            requireOtherEnabledAdmin(id);
        }
        if (id.equals(adminSub) && !enabled) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You cannot disable your own account");
        }
        try {
            keycloak.setUserEnabled(id, enabled);
        } catch (RuntimeException e) {
            log.error("Keycloak setUserEnabled failed for {}", id, e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The identity provider is unavailable");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("from", user.enabled());
        detail.put("to", enabled);
        audit.record("USER", entityId(id), "USER_ENABLED_CHANGED", admin.userId(), detail);
        if (!enabled) {
            endSessions(id);
        }
        return new KeycloakUserSummary(id, user.email(), user.firstName(), user.lastName(), enabled, user.roles());
    }

    private KeycloakUserSummary requireInternal(String id) {
        KeycloakUserSummary user;
        try {
            user = keycloak.findUserById(id).orElse(null);
        } catch (RuntimeException e) {
            log.error("Keycloak findUserById failed for {}", id, e);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The identity provider is unavailable");
        }
        if (user == null || user.roles().contains("vendor_role")
                || user.roles().stream().noneMatch(INTERNAL_ROLES::contains)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found");
        }
        return user;
    }

    private static void requireRoles(Set<String> roles) {
        if (roles == null || roles.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "At least one role is required");
        }
        if (!INTERNAL_ROLES.containsAll(roles)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Roles must be among sme_role, legal_role and admin_role");
        }
    }

    static UUID entityId(String keycloakId) {
        return UUID.nameUUIDFromBytes(keycloakId.getBytes(StandardCharsets.UTF_8));
    }
}
