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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * Runs against the dockerised dev stack (docker compose up -d keycloak mailpit); excluded from the default build.
 * ./mvnw test -Dtest.excluded.groups=none -Dgroups=keycloak -Dtest=KeycloakAdminClientIT
 */
@Tag("keycloak")
class KeycloakAdminClientIT {

    static final String BASE = "http://localhost:8180";
    static final String MAILPIT = "http://localhost:8025";

    static KeycloakAdminClientImpl client;

    @BeforeAll
    static void waitForKeycloak() {
        client = new KeycloakAdminClientImpl(BASE, "rfi", "rfi-portal-backend", "REDACTED-SECRET");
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
}
