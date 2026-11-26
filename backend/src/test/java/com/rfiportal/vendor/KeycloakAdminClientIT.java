package com.rfiportal.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.keycloak.KeycloakAdminClientImpl;
import com.rfiportal.keycloak.KeycloakUserExistsException;
import com.rfiportal.keycloak.KeycloakUserInfo;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * Runs against the dockerised dev stack (docker compose up -d keycloak mailpit); excluded from the default build.
 * set -a; source ../.env; set +a   # KC_IT_* written by scripts/gen-env.sh
 * ./mvnw test -Dtest.excluded.groups=none -Dgroups=keycloak -Dtest=KeycloakAdminClientIT
 */
@Tag("keycloak")
class KeycloakAdminClientIT {

    static final String BASE = "http://localhost:8180";
    static final String MAILPIT = "http://localhost:8025";

    static KeycloakAdminClientImpl client;

    @BeforeAll
    static void waitForKeycloak() {
        String secret = System.getenv("KC_IT_CLIENT_SECRET");
        assumeTrue(secret != null && !secret.isBlank(), "KC_IT_CLIENT_SECRET is not set: run scripts/gen-env.sh, then "
                + "`set -a; source .env; set +a` before running the keycloak ITs");
        client = new KeycloakAdminClientImpl(BASE, "rfi", "rfi-portal-backend", secret);
        await().atMost(Duration.ofSeconds(120)).pollInterval(Duration.ofSeconds(2)).ignoreExceptions()
                .until(() -> client.findUserByEmail("nobody@example.com") != null);
    }

    @Test
    void createUser_mapsVendorRole_setsRequiredActions_sendsEmail_andDeleteCleansUp() {
        String email = "it-" + UUID.randomUUID() + "@example.com";
        String id = client.createVendorUser(email, "It", "Vendor");
        try {
            KeycloakUserInfo info = client.findUserByEmail(email).orElseThrow();
            assertThat(info.id()).isEqualTo(id);
            assertThat(info.roles()).containsExactly("vendor_role");
            assertThat(info.requiredActions()).containsExactlyInAnyOrder("VERIFY_EMAIL", "UPDATE_PASSWORD");
            assertThat(info.emailVerified()).isFalse();
            assertThat(info.createdAt()).isBetween(java.time.Instant.now().minusSeconds(120), java.time.Instant.now().plusSeconds(5));

            assertThatThrownBy(() -> client.createVendorUser(email, "It", "Again"))
                    .isInstanceOf(KeycloakUserExistsException.class);

            client.sendSetPasswordEmail(id);
            RestClient mail = RestClient.create(MAILPIT);
            await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> {
                JsonNode found = mail.get().uri("/api/v1/search?query={q}", "to:" + email).retrieve().body(JsonNode.class);
                assertThat(found.path("messages_count").asInt()).isPositive();
            });
        } finally {
            client.deleteUser(id);
        }
        assertThat(client.findUserByEmail(email)).isEqualTo(Optional.empty());
    }

    @Test
    void findEmailsByRole_returnsSeededUsersOfThatRole() {
        assertThat(client.findEmailsByRole("legal_role")).contains("legal@example.com").doesNotContain("sme@example.com");
        assertThat(client.findEmailsByRole("sme_role")).contains("sme@example.com").doesNotContain("legal@example.com");
    }

    @Test
    void internalUsers_createListSetRolesEnable_andVendorsExcluded() {
        String email = "it-int-" + UUID.randomUUID() + "@example.com";
        String id = client.createInternalUser(email, "It", "Internal", "sme_role");
        String vendorEmail = "it-ven-" + UUID.randomUUID() + "@example.com";
        String vendorId = client.createVendorUser(vendorEmail, "It", "Vendor");
        try {
            assertThatThrownBy(() -> client.createInternalUser(email, "It", "Again", "sme_role"))
                    .isInstanceOf(KeycloakUserExistsException.class);
            KeycloakUserInfo info = client.findUserByEmail(email).orElseThrow();
            assertThat(info.roles()).containsExactly("sme_role");
            assertThat(info.requiredActions()).containsExactlyInAnyOrder("VERIFY_EMAIL", "UPDATE_PASSWORD", "CONFIGURE_TOTP");

            var all = client.listInternalUsers(0, 100);
            assertThat(all).extracting(u -> u.email()).contains("sme@example.com", "legal@example.com", email)
                    .doesNotContain(vendorEmail);
            assertThat(client.listInternalUsers(0, 1)).hasSize(1);
            assertThat(client.listInternalUsers(1, 1)).hasSize(1)
                    .first().isNotEqualTo(client.listInternalUsers(0, 1).get(0));

            client.setInternalRoles(id, java.util.Set.of("legal_role", "admin_role"));
            assertThat(client.findUserById(id).orElseThrow().roles()).containsExactlyInAnyOrder("legal_role", "admin_role");
            client.setInternalRoles(id, java.util.Set.of("legal_role"));
            assertThat(client.findUserById(id).orElseThrow().roles()).containsExactly("legal_role");

            client.setUserEnabled(id, false);
            var disabled = client.findUserById(id).orElseThrow();
            assertThat(disabled.enabled()).isFalse();
            assertThat(disabled.email()).isEqualTo(email);
            assertThat(disabled.firstName()).isEqualTo("It");
            assertThat(disabled.lastName()).isEqualTo("Internal");
            client.setUserEnabled(id, true);
            var enabled = client.findUserById(id).orElseThrow();
            assertThat(enabled.enabled()).isTrue();
            assertThat(enabled.email()).isEqualTo(email);
            assertThat(enabled.firstName()).isEqualTo("It");
            assertThat(enabled.lastName()).isEqualTo("Internal");

            client.logoutUser(id); // no sessions: must still succeed (204)

            assertThatThrownBy(() -> client.createInternalUser(vendorEmail, "It", "Clash", "sme_role"))
                    .isInstanceOf(KeycloakUserExistsException.class);
            assertThat(client.findUserById(vendorId).orElseThrow().roles()).containsExactly("vendor_role");
            assertThat(client.findUserById(vendorId).orElseThrow().lastName()).isEqualTo("Vendor");

            assertThat(client.findUserById(vendorId).orElseThrow().roles()).containsExactly("vendor_role");
            assertThat(client.findUserById(UUID.randomUUID().toString())).isEmpty();
        } finally {
            client.deleteUser(id);
            client.deleteUser(vendorId);
        }
    }
}
