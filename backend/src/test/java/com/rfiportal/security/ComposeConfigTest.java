package com.rfiportal.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.FileReader;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/** Structure of docker-compose.yml: Keycloak persists in Postgres, bootstrapped by a one-shot service, no inline secrets. */
class ComposeConfigTest {

    static Map<String, Object> services;

    @SuppressWarnings("unchecked")
    @BeforeAll
    static void load() throws Exception {
        try (var in = new FileReader("../docker-compose.yml")) {
            Map<String, Object> root = new Yaml().load(in);
            services = (Map<String, Object>) root.get("services");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> svc(String name) {
        return (Map<String, Object>) services.get(name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(String name) {
        return (Map<String, Object>) svc(name).get("environment");
    }

    @Test
    void keycloakStoresItsDataInPostgres() {
        Map<String, Object> e = env("keycloak");
        assertThat(e.get("KC_DB")).isEqualTo("postgres");
        assertThat(String.valueOf(e.get("KC_DB_URL"))).isEqualTo("jdbc:postgresql://postgres:5432/keycloak");
        assertThat(e.get("KC_DB_USERNAME")).isEqualTo("keycloak");
        assertThat(String.valueOf(e.get("KC_DB_PASSWORD"))).startsWith("${KEYCLOAK_DB_PASSWORD");
    }

    @SuppressWarnings("unchecked")
    @Test
    void keycloakWaitsForTheDatabaseBootstrap() {
        assertThat(services).containsKey("keycloak-db-init");
        Map<String, Object> deps = (Map<String, Object>) svc("keycloak").get("depends_on");
        assertThat(((Map<String, Object>) deps.get("keycloak-db-init")).get("condition"))
                .isEqualTo("service_completed_successfully");
        assertThat(((Map<String, Object>) deps.get("postgres")).get("condition")).isEqualTo("service_healthy");
        Map<String, Object> init = svc("keycloak-db-init");
        assertThat(init.get("image")).isEqualTo(svc("postgres").get("image"));
        // same (empty) profile set as keycloak, so the infra-only `docker compose up -d` still works
        assertThat(init.get("profiles")).isEqualTo(svc("keycloak").get("profiles"));
        assertThat(((Map<String, Object>) init.get("depends_on")).get("postgres")).isNotNull();
    }

    @Test
    void initScriptIsIdempotentAndDoesNotEchoTheSecret() throws Exception {
        String sql = Files.readString(new File("../keycloak/db-init.sql").toPath());
        assertThat(sql).contains("pg_roles", "pg_database", "\\gexec", "printenv KEYCLOAK_DB_PASSWORD");
        assertThat(sql).doesNotContain("PASSWORD '");
    }

    @Test
    void destructiveResetSwitchIsNotWiredIntoCompose() throws Exception {
        // only scripts/reset-keycloak.sh may pass it (docker compose run -e); a stray shell/.env value must never drop the database
        assertThat(env("keycloak-db-init")).doesNotContainKey("KEYCLOAK_DB_RESET");
        assertThat(Files.readString(new File("../docker-compose.yml").toPath())).doesNotContain("KEYCLOAK_DB_RESET");
        assertThat(Files.readString(new File("../scripts/reset-keycloak.sh").toPath())).contains("-e KEYCLOAK_DB_RESET=1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void noInlinePasswordsInCompose() {
        List<String> secretKeys = List.of("PASSWORD", "SECRET", "CRYPTO_KEY");
        for (var s : services.entrySet()) {
            Object envs = ((Map<String, Object>) s.getValue()).get("environment");
            if (!(envs instanceof Map<?, ?> m)) continue;
            for (var kv : m.entrySet()) {
                String key = String.valueOf(kv.getKey());
                if (secretKeys.stream().noneMatch(key::contains)) continue;
                assertThat(String.valueOf(kv.getValue()))
                        .as(s.getKey() + "." + key + " must come from the environment")
                        .startsWith("${");
            }
        }
    }
}
