package com.rfiportal.notify;

import com.rfiportal.keycloak.KeycloakAdminClient;
import com.rfiportal.keycloak.KeycloakUserInfo;
import com.rfiportal.keycloak.KeycloakUserExistsException;
import com.rfiportal.keycloak.KeycloakUserSummary;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/** Test double for the Keycloak admin client; only role lookups are meaningful. */
public class FakeKeycloakAdminClient implements KeycloakAdminClient {

    private final List<String> legalEmails = new CopyOnWriteArrayList<>();
    private volatile boolean failLookups;
    private volatile Runnable beforeLookup = () -> {};

    private final Map<String, KeycloakUserSummary> users = new ConcurrentHashMap<>();
    private final List<String> loggedOut = new CopyOnWriteArrayList<>();
    private final List<String> emailsSentTo = new CopyOnWriteArrayList<>();

    public void reset() {
        users.clear();
        emailsSentTo.clear();
        loggedOut.clear();
        failLogout = false;
        legalEmails.clear();
        failLookups = false;
        beforeLookup = () -> {};
    }

    public void setBeforeLookup(Runnable r) { this.beforeLookup = r; }

    public void setLegalEmails(List<String> emails) {
        legalEmails.clear();
        legalEmails.addAll(emails);
    }

    public void setFailLookups(boolean fail) { this.failLookups = fail; }

    @Override
    public List<String> findEmailsByRole(String role) {
        beforeLookup.run();
        if (failLookups) {
            throw new IllegalStateException("Keycloak down (test)");
        }
        return "legal_role".equals(role) ? List.copyOf(legalEmails) : List.of();
    }

    @Override
    public String createVendorUser(String email, String firstName, String lastName) { throw new UnsupportedOperationException(); }

    @Override
    public void sendSetPasswordEmail(String keycloakUserId) { emailsSentTo.add(keycloakUserId); }

    @Override
    public Optional<KeycloakUserInfo> findUserByEmail(String email) { return Optional.empty(); }

    @Override
    public void deleteUser(String keycloakUserId) { throw new UnsupportedOperationException(); }

    public void addUser(String id, String email, String first, String last, boolean enabled, Set<String> roles) {
        users.put(id, new KeycloakUserSummary(id, email, first, last, enabled, new TreeSet<>(roles)));
    }

    public Set<String> rolesOf(String id) { return users.get(id).roles(); }

    public boolean isEnabled(String id) { return users.get(id).enabled(); }

    public List<String> emailsSentTo() { return List.copyOf(emailsSentTo); }

    @Override
    public String createInternalUser(String email, String firstName, String lastName, String role) {
        if (users.values().stream().anyMatch(u -> u.email().equalsIgnoreCase(email))) {
            throw new KeycloakUserExistsException("exists", null);
        }
        String id = UUID.randomUUID().toString();
        addUser(id, email, firstName, lastName, true, Set.of(role));
        return id;
    }

    @Override
    public List<KeycloakUserSummary> listInternalUsers(int first, int max) {
        List<KeycloakUserSummary> all = new ArrayList<>(users.values().stream()
                .filter(u -> !u.roles().contains("vendor_role") && !u.roles().isEmpty())
                .sorted(Comparator.comparing((KeycloakUserSummary u) -> u.email().toLowerCase(java.util.Locale.ROOT)).thenComparing(KeycloakUserSummary::id)).toList());
        return all.stream().skip(first).limit(max).toList();
    }

    @Override
    public Optional<KeycloakUserSummary> findUserById(String id) { return Optional.ofNullable(users.get(id)); }

    @Override
    public void setInternalRoles(String id, Set<String> roles) {
        KeycloakUserSummary u = users.get(id);
        Set<String> next = new TreeSet<>(u.roles());
        next.removeIf(r -> !r.equals("vendor_role"));
        next.addAll(roles);
        users.put(id, new KeycloakUserSummary(id, u.email(), u.firstName(), u.lastName(), u.enabled(), next));
    }

    @Override
    public void setUserEnabled(String id, boolean enabled) {
        KeycloakUserSummary u = users.get(id);
        users.put(id, new KeycloakUserSummary(id, u.email(), u.firstName(), u.lastName(), enabled, u.roles()));
    }

    public List<String> loggedOut() { return List.copyOf(loggedOut); }

    @Override
    public void logoutUser(String id) {
        if (failLogout) throw new IllegalStateException("logout down (test)");
        loggedOut.add(id);
    }

    private volatile boolean failLogout;

    public void setFailLogout(boolean f) { failLogout = f; }
}
