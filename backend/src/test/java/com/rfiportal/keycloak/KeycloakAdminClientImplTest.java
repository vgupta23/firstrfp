package com.rfiportal.keycloak;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Talks to a throw-away local HTTP server that records what the client sends. */
class KeycloakAdminClientImplTest {

    private HttpServer server;
    private final List<JsonNode> createdUsers = new CopyOnWriteArrayList<>();
    private KeycloakAdminClientImpl client;

    @BeforeEach
    void start() throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/realms/rfi/protocol/openid-connect/token", ex -> {
            reply(ex, 200, "{\"access_token\":\"t\",\"expires_in\":300}");
        });
        server.createContext("/admin/realms/rfi/users", ex -> {
            if ("POST".equals(ex.getRequestMethod()) && ex.getRequestURI().getPath().equals("/admin/realms/rfi/users")) {
                createdUsers.add(mapper.readTree(ex.getRequestBody()));
                ex.getResponseHeaders().add("Location", "http://localhost/admin/realms/rfi/users/new-id");
                reply(ex, 201, "");
            } else {
                ex.getRequestBody().readAllBytes();
                reply(ex, 204, "");
            }
        });
        server.createContext("/admin/realms/rfi/roles", ex -> reply(ex, 200, "{\"id\":\"r\",\"name\":\"x\"}"));
        server.start();
        client = new KeycloakAdminClientImpl("http://127.0.0.1:" + server.getAddress().getPort(), "rfi",
                "rfi-portal-backend", "secret");
    }

    @AfterEach
    void stop() { server.stop(0); }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            ex.getResponseBody().write(bytes);
        }
        ex.close();
    }

    private static List<String> actions(JsonNode user) {
        List<String> out = new java.util.ArrayList<>();
        user.path("requiredActions").forEach(n -> out.add(n.asText()));
        return out;
    }

    @Test
    void createInternalUser_requiresTotpEnrolmentAsWell() {
        client.createInternalUser("staff@example.com", "S", "Taff", "sme_role");
        assertThat(createdUsers).hasSize(1);
        assertThat(actions(createdUsers.get(0)))
                .containsExactlyInAnyOrder("VERIFY_EMAIL", "UPDATE_PASSWORD", "CONFIGURE_TOTP");
    }

    @Test
    void createVendorUser_isNotForcedToEnrolTotp() {
        client.createVendorUser("vendor@example.com", "V", "Endor");
        assertThat(actions(createdUsers.get(0))).containsExactlyInAnyOrder("VERIFY_EMAIL", "UPDATE_PASSWORD");
    }
}
