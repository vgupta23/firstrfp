package com.rfiportal.notify;

import com.rfiportal.keycloak.KeycloakAdminClient;
import com.rfiportal.keycloak.KeycloakUserInfo;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/** Test double for the Keycloak admin client; only role lookups are meaningful. */
public class FakeKeycloakAdminClient implements KeycloakAdminClient {

    private final List<String> legalEmails = new CopyOnWriteArrayList<>();
    private volatile boolean failLookups;
    private volatile Runnable beforeLookup = () -> {};

    public void reset() {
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
    public void sendSetPasswordEmail(String keycloakUserId) { throw new UnsupportedOperationException(); }

    @Override
    public Optional<KeycloakUserInfo> findUserByEmail(String email) { return Optional.empty(); }

    @Override
    public void deleteUser(String keycloakUserId) { throw new UnsupportedOperationException(); }
}
