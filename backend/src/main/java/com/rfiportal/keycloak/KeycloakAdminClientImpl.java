package com.rfiportal.keycloak;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.TreeSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Keycloak admin REST API client using a client-credentials token of the rfi-portal-backend service account. */
@Component
public class KeycloakAdminClientImpl implements KeycloakAdminClient {

    private static final Logger log = LoggerFactory.getLogger(KeycloakAdminClientImpl.class);
    private static final List<String> ACTIONS = List.of("VERIFY_EMAIL", "UPDATE_PASSWORD");
    /** Internal users (sme/legal/admin) must also enrol an authenticator: the realm requires OTP for those roles. */
    private static final List<String> INTERNAL_ACTIONS = List.of("VERIFY_EMAIL", "UPDATE_PASSWORD", "CONFIGURE_TOTP");
    private static final String VENDOR_ROLE = "vendor_role";
    static final Set<String> INTERNAL_ROLES = Set.of("sme_role", "legal_role", "admin_role");
    private static final int ROLE_PAGE_SIZE = 100;
    private static final Duration TOKEN_SAFETY_MARGIN = Duration.ofSeconds(30);

    private final RestClient http;
    private final String realm;
    private final String clientId;
    private final String clientSecret;

    private String cachedToken;
    private Instant cachedTokenValidUntil = Instant.EPOCH;

    public KeycloakAdminClientImpl(
            @Value("${keycloak.admin.base-url}") String baseUrl,
            @Value("${keycloak.admin.realm}") String realm,
            @Value("${keycloak.admin.client-id}") String clientId,
            @Value("${keycloak.admin.client-secret:}") String clientSecret) {
        if (clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalArgumentException(
                    "keycloak.admin.client-secret is not set (env KEYCLOAK_ADMIN_CLIENT_SECRET); "
                            + "for local development run with the 'dev' Spring profile");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(10000);
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
        this.realm = realm;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    @Override
    public String createVendorUser(String email, String firstName, String lastName) {
        String id = createUser(email, firstName, lastName, ACTIONS);
        try {
            mapVendorRole(id);
        } catch (RuntimeException e) {
            try {
                deleteUser(id);
            } catch (RuntimeException cleanup) {
                log.error("Could not delete Keycloak user {} after role mapping failed", id, cleanup);
            }
            throw e;
        }
        return id;
    }

    private String createUser(String email, String firstName, String lastName, List<String> requiredActions) {
        Map<String, Object> user = Map.of(
                "username", email,
                "email", email,
                "firstName", firstName,
                "lastName", lastName,
                "enabled", true,
                "emailVerified", false,
                "requiredActions", requiredActions);
        ResponseEntity<Void> res;
        try {
            res = http.post()
                    .uri("/admin/realms/{realm}/users", realm)
                    .header("Authorization", bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(user)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.Conflict e) {
            throw new KeycloakUserExistsException("Keycloak user already exists", e);
        }
        URI location = res.getHeaders().getLocation();
        if (location == null || location.getPath() == null) {
            throw new IllegalStateException("Keycloak did not return the new user's location");
        }
        String path = location.getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private void mapVendorRole(String userId) {
        addRoles(userId, Set.of(VENDOR_ROLE));
    }

    private JsonNode roleRepresentation(String role) {
        return http.get()
                .uri("/admin/realms/{realm}/roles/{role}", realm, role)
                .header("Authorization", bearer())
                .retrieve()
                .body(JsonNode.class);
    }

    private void addRoles(String userId, Set<String> roles) {
        if (roles.isEmpty()) {
            return;
        }
        List<JsonNode> reps = roles.stream().sorted().map(this::roleRepresentation).toList();
        http.post()
                .uri("/admin/realms/{realm}/users/{id}/role-mappings/realm", realm, userId)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .body(reps)
                .retrieve()
                .toBodilessEntity();
    }

    private void removeRoles(String userId, Set<String> roles) {
        if (roles.isEmpty()) {
            return;
        }
        List<JsonNode> reps = roles.stream().sorted().map(this::roleRepresentation).toList();
        http.method(org.springframework.http.HttpMethod.DELETE)
                .uri("/admin/realms/{realm}/users/{id}/role-mappings/realm", realm, userId)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .body(reps)
                .retrieve()
                .toBodilessEntity();
    }

    private Set<String> mappedRoles(String userId) {
        JsonNode mapped = http.get()
                .uri("/admin/realms/{realm}/users/{id}/role-mappings/realm", realm, userId)
                .header("Authorization", bearer())
                .retrieve()
                .body(JsonNode.class);
        Set<String> roles = new HashSet<>();
        if (mapped != null) {
            mapped.forEach(r -> {
                String name = r.path("name").asText();
                if (!name.startsWith("default-roles-")) {
                    roles.add(name);
                }
            });
        }
        return roles;
    }

    @Override
    public String createInternalUser(String email, String firstName, String lastName, String role) {
        if (!INTERNAL_ROLES.contains(role)) {
            throw new IllegalArgumentException("Not an internal role: " + role);
        }
        String id = createUser(email, firstName, lastName, INTERNAL_ACTIONS);
        try {
            addRoles(id, Set.of(role));
        } catch (RuntimeException e) {
            try {
                deleteUser(id);
            } catch (RuntimeException cleanup) {
                log.error("Could not delete Keycloak user {} after role mapping failed", id, cleanup);
            }
            throw e;
        }
        return id;
    }

    @Override
    public List<KeycloakUserSummary> listInternalUsers(int first, int max) {
        Map<String, JsonNode> byId = new java.util.LinkedHashMap<>();
        Map<String, Set<String>> rolesById = new HashMap<>();
        for (String role : INTERNAL_ROLES) {
            for (JsonNode u : roleMembers(role)) {
                String id = u.path("id").asText();
                byId.putIfAbsent(id, u);
                rolesById.computeIfAbsent(id, k -> new TreeSet<>()).add(role);
            }
        }
        for (JsonNode u : roleMembers(VENDOR_ROLE)) {
            byId.remove(u.path("id").asText());
        }
        return byId.values().stream()
                .map(u -> new KeycloakUserSummary(u.path("id").asText(), u.path("email").asText(""),
                        u.path("firstName").asText(""), u.path("lastName").asText(""),
                        u.path("enabled").asBoolean(false), rolesById.get(u.path("id").asText())))
                .sorted(Comparator.comparing((KeycloakUserSummary u) -> u.email().toLowerCase(Locale.ROOT))
                        .thenComparing(KeycloakUserSummary::id))
                .skip(first)
                .limit(max)
                .toList();
    }

    private List<JsonNode> roleMembers(String role) {
        List<JsonNode> all = new ArrayList<>();
        for (int first = 0;; first += ROLE_PAGE_SIZE) {
            int offset = first;
            JsonNode page = http.get()
                    .uri(b -> b.path("/admin/realms/{realm}/roles/{role}/users")
                            .queryParam("first", offset)
                            .queryParam("max", ROLE_PAGE_SIZE)
                            .build(realm, role))
                    .header("Authorization", bearer())
                    .retrieve()
                    .body(JsonNode.class);
            if (page == null || !page.isArray()) {
                break;
            }
            page.forEach(all::add);
            if (page.size() < ROLE_PAGE_SIZE) {
                break;
            }
        }
        return all;
    }

    @Override
    public Optional<KeycloakUserSummary> findUserById(String keycloakUserId) {
        JsonNode u;
        try {
            u = http.get()
                    .uri("/admin/realms/{realm}/users/{id}", realm, keycloakUserId)
                    .header("Authorization", bearer())
                    .retrieve()
                    .body(JsonNode.class);
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
        if (u == null || !u.hasNonNull("id")) {
            return Optional.empty();
        }
        return Optional.of(new KeycloakUserSummary(u.path("id").asText(), u.path("email").asText(""),
                u.path("firstName").asText(""), u.path("lastName").asText(""), u.path("enabled").asBoolean(false),
                mappedRoles(keycloakUserId)));
    }

    @Override
    public void setInternalRoles(String keycloakUserId, Set<String> roles) {
        Set<String> current = mappedRoles(keycloakUserId);
        Set<String> toAdd = new HashSet<>(roles);
        toAdd.removeAll(current);
        Set<String> toRemove = new HashSet<>(current);
        toRemove.retainAll(INTERNAL_ROLES);
        toRemove.removeAll(roles);
        addRoles(keycloakUserId, toAdd);
        removeRoles(keycloakUserId, toRemove);
    }

    @Override
    public void logoutUser(String keycloakUserId) {
        http.post()
                .uri("/admin/realms/{realm}/users/{id}/logout", realm, keycloakUserId)
                .header("Authorization", bearer())
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public void setUserEnabled(String keycloakUserId, boolean enabled) {
        http.put()
                .uri("/admin/realms/{realm}/users/{id}", realm, keycloakUserId)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("enabled", enabled))
                .retrieve()
                .toBodilessEntity();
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
    public Optional<KeycloakUserInfo> findUserByEmail(String email) {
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
        JsonNode u = users.get(0);
        String id = u.path("id").asText(null);
        if (id == null) {
            return Optional.empty();
        }
        Set<String> actions = new HashSet<>();
        u.path("requiredActions").forEach(a -> actions.add(a.asText()));
        JsonNode mapped = http.get()
                .uri("/admin/realms/{realm}/users/{id}/role-mappings/realm", realm, id)
                .header("Authorization", bearer())
                .retrieve()
                .body(JsonNode.class);
        Set<String> roles = new HashSet<>();
        if (mapped != null) {
            mapped.forEach(r -> {
                String name = r.path("name").asText();
                if (!name.startsWith("default-roles-")) {
                    roles.add(name);
                }
            });
        }
        long created = u.path("createdTimestamp").asLong(0);
        Instant createdAt = created > 0 ? Instant.ofEpochMilli(created) : Instant.now();
        return Optional.of(new KeycloakUserInfo(id, u.path("emailVerified").asBoolean(false), actions, roles, createdAt));
    }

    @Override
    public void deleteUser(String keycloakUserId) {
        http.delete()
                .uri("/admin/realms/{realm}/users/{id}", realm, keycloakUserId)
                .header("Authorization", bearer())
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public List<String> findEmailsByRole(String role) {
        List<String> emails = new ArrayList<>();
        for (int first = 0;; first += ROLE_PAGE_SIZE) {
            int offset = first;
            JsonNode page = http.get()
                    .uri(b -> b.path("/admin/realms/{realm}/roles/{role}/users")
                            .queryParam("first", offset)
                            .queryParam("max", ROLE_PAGE_SIZE)
                            .build(realm, role))
                    .header("Authorization", bearer())
                    .retrieve()
                    .body(JsonNode.class);
            if (page == null || !page.isArray()) {
                break;
            }
            for (JsonNode u : page) {
                String email = u.path("email").asText("").strip();
                if (u.path("enabled").asBoolean(false) && !email.isEmpty()) {
                    emails.add(email);
                }
            }
            if (page.size() < ROLE_PAGE_SIZE) {
                break;
            }
        }
        return emails;
    }

    private synchronized String bearer() {
        Instant now = Instant.now();
        if (cachedToken != null && now.isBefore(cachedTokenValidUntil)) {
            return "Bearer " + cachedToken;
        }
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
        cachedToken = token.get("access_token").asText();
        cachedTokenValidUntil = now.plusSeconds(token.path("expires_in").asLong(60)).minus(TOKEN_SAFETY_MARGIN);
        return "Bearer " + cachedToken;
    }
}
