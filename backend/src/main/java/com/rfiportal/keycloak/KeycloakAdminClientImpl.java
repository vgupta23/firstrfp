package com.rfiportal.keycloak;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/** Keycloak admin REST API client using a client-credentials token of the rfi-portal-backend service account. */
@Component
public class KeycloakAdminClientImpl implements KeycloakAdminClient {

    private static final List<String> ACTIONS = List.of("VERIFY_EMAIL", "UPDATE_PASSWORD");

    private final RestClient http;
    private final String realm;
    private final String clientId;
    private final String clientSecret;

    public KeycloakAdminClientImpl(
            @Value("${keycloak.admin.base-url}") String baseUrl,
            @Value("${keycloak.admin.realm}") String realm,
            @Value("${keycloak.admin.client-id}") String clientId,
            @Value("${keycloak.admin.client-secret}") String clientSecret) {
        this.http = RestClient.builder().baseUrl(baseUrl).build();
        this.realm = realm;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    @Override
    public String createVendorUser(String email, String firstName, String lastName) {
        Map<String, Object> user = Map.of(
                "username", email,
                "email", email,
                "firstName", firstName,
                "lastName", lastName,
                "enabled", true,
                "emailVerified", false,
                "requiredActions", ACTIONS,
                "realmRoles", List.of("vendor_role"));
        ResponseEntity<Void> res = http.post()
                .uri("/admin/realms/{realm}/users", realm)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .body(user)
                .retrieve()
                .toBodilessEntity();
        URI location = res.getHeaders().getLocation();
        if (location == null || location.getPath() == null) {
            throw new IllegalStateException("Keycloak did not return the new user's location");
        }
        String path = location.getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    @Override
    public void sendSetPasswordEmail(String keycloakUserId) {
        http.put()
                .uri(b -> b.path("/admin/realms/{realm}/users/{id}/execute-actions-email")
                        .queryParam("lifespan", 86400)
                        .build(realm, keycloakUserId))
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ACTIONS)
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public Optional<String> findUserIdByEmail(String email) {
        JsonNode users = http.get()
                .uri(b -> b.path("/admin/realms/{realm}/users")
                        .queryParam("email", "{email}")
                        .queryParam("exact", true)
                        .build(realm, email))
                .header("Authorization", bearer())
                .retrieve()
                .body(JsonNode.class);
        if (users == null || !users.isArray() || users.isEmpty()) {
            return Optional.empty();
        }
        return Optional.ofNullable(users.get(0).path("id").asText(null));
    }

    @Override
    public void deleteUser(String keycloakUserId) {
        http.delete()
                .uri("/admin/realms/{realm}/users/{id}", realm, keycloakUserId)
                .header("Authorization", bearer())
                .retrieve()
                .toBodilessEntity();
    }

    private String bearer() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        JsonNode token = http.post()
                .uri("/realms/{realm}/protocol/openid-connect/token", realm)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(JsonNode.class);
        if (token == null || !token.hasNonNull("access_token")) {
            throw new IllegalStateException("Keycloak token response had no access_token");
        }
        return "Bearer " + token.get("access_token").asText();
    }
}
