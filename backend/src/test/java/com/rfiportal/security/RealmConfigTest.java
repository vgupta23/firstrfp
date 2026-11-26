package com.rfiportal.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Structure of keycloak/rfi-realm.template.json (the behaviour against a real Keycloak is in KeycloakRealmIT). */
class RealmConfigTest {

    static JsonNode realm;

    @BeforeAll
    static void load() throws Exception {
        realm = new ObjectMapper().readTree(new File("../keycloak/rfi-realm.template.json"));
    }

    private static List<JsonNode> list(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).toList();
    }

    private static JsonNode flow(String alias) {
        return list(realm.path("authenticationFlows")).stream().filter(f -> alias.equals(f.path("alias").asText()))
                .findFirst().orElseThrow(() -> new AssertionError("no flow " + alias));
    }

    private static JsonNode config(String alias) {
        return list(realm.path("authenticatorConfig")).stream().filter(c -> alias.equals(c.path("alias").asText()))
                .findFirst().orElseThrow(() -> new AssertionError("no config " + alias));
    }

    /** All conditional-user-role conditions of the flow tree under the given top-level flow, as role -> negate. */
    private static List<String> roleConditions(String flowAlias) {
        List<String> out = new ArrayList<>();
        for (JsonNode ex : list(flow(flowAlias).path("authenticationExecutions"))) {
            if (ex.path("authenticatorFlow").asBoolean()) {
                out.addAll(roleConditions(ex.path("flowAlias").asText()));
            } else if ("conditional-user-role".equals(ex.path("authenticator").asText())) {
                JsonNode c = config(ex.path("authenticatorConfig").asText()).path("config");
                out.add(c.path("condUserRole").asText() + ":" + c.path("negate").asText());
            }
        }
        return out;
    }

    @Test
    void browserFlowIsTheRoleOtpFlow() {
        assertThat(realm.path("browserFlow").asText()).isEqualTo("browser-role-otp");
        JsonNode f = flow("browser-role-otp");
        assertThat(f.path("topLevel").asBoolean()).isTrue();
        assertThat(f.path("builtIn").asBoolean()).isFalse();
    }

    @Test
    void otpIsConditionalOnTheThreeInternalRolesAndNotOnVendors() {
        List<String> conds = roleConditions("browser-role-otp");
        assertThat(conds).contains("sme_role:false", "legal_role:false", "admin_role:false");
        assertThat(conds.stream().map(c -> c.split(":")[0])).doesNotContain("vendor_role");
        // every conditional subflow ends in a REQUIRED OTP form
        List<JsonNode> otpSubflows = list(realm.path("authenticationFlows")).stream()
                .filter(f -> f.path("alias").asText().startsWith("browser-role-otp Conditional OTP")).toList();
        assertThat(otpSubflows).hasSize(3);
        for (JsonNode sub : otpSubflows) {
            List<JsonNode> exs = list(sub.path("authenticationExecutions"));
            JsonNode last = exs.get(exs.size() - 1);
            assertThat(last.path("authenticator").asText()).isEqualTo("auth-otp-form");
            assertThat(last.path("requirement").asText()).isEqualTo("REQUIRED");
        }
        // the subflows are CONDITIONAL inside the forms subflow, after the username/password form
        JsonNode forms = flow("browser-role-otp forms");
        List<JsonNode> formExs = list(forms.path("authenticationExecutions"));
        assertThat(formExs.get(0).path("authenticator").asText()).isEqualTo("auth-username-password-form");
        assertThat(formExs.get(0).path("requirement").asText()).isEqualTo("REQUIRED");
        assertThat(formExs.subList(1, formExs.size())).allSatisfy(e -> {
            assertThat(e.path("authenticatorFlow").asBoolean()).isTrue();
            assertThat(e.path("requirement").asText()).isEqualTo("CONDITIONAL");
        });
    }

    @Test
    void allDefaultFlowsStillExistAndAreBound() {
        // importing authenticationFlows replaces Keycloak's defaults, so the standard ones must be present
        for (String alias : List.of("browser", "direct grant", "registration", "reset credentials", "clients",
                "first broker login", "docker auth", "saml ecp")) {
            assertThat(flow(alias).path("builtIn").asBoolean()).as(alias).isTrue();
        }
        assertThat(realm.path("directGrantFlow").asText()).isEqualTo("direct grant");
        assertThat(realm.path("resetCredentialsFlow").asText()).isEqualTo("reset credentials");
        assertThat(realm.path("clientAuthenticationFlow").asText()).isEqualTo("clients");
    }

    @Test
    void otpPolicyIsTotpSha1SixDigitsThirtySeconds() {
        assertThat(realm.path("otpPolicyType").asText()).isEqualTo("totp");
        assertThat(realm.path("otpPolicyAlgorithm").asText()).isEqualTo("HmacSHA1");
        assertThat(realm.path("otpPolicyDigits").asInt()).isEqualTo(6);
        assertThat(realm.path("otpPolicyPeriod").asInt()).isEqualTo(30);
    }

    @Test
    void sessionsTokensAndBruteForce() {
        assertThat(realm.path("accessTokenLifespan").asInt()).isEqualTo(300);
        assertThat(realm.path("ssoSessionIdleTimeout").asInt()).isEqualTo(1800);
        assertThat(realm.path("ssoSessionMaxLifespan").asInt()).isEqualTo(36000);
        assertThat(realm.path("bruteForceProtected").asBoolean()).isTrue();
        assertThat(realm.path("failureFactor").asInt()).isEqualTo(5);
        assertThat(realm.path("waitIncrementSeconds").asInt()).isEqualTo(60);
        assertThat(realm.path("maxFailureWaitSeconds").asInt()).isEqualTo(900);
        assertThat(realm.path("passwordPolicy").asText()).isEqualTo("length(12) and notUsername");
        assertThat(realm.path("sslRequired").asText()).isEqualTo("none"); // dev only, see README
    }

    @Test
    void templateHasNoSeededUsersAndNoSecrets() throws Exception {
        // only service-account users (no credentials) are structural; the seeded accounts are generated per install
        for (JsonNode u : list(realm.path("users"))) {
            assertThat(u.path("username").asText()).startsWith("service-account-");
            assertThat(u.has("credentials")).isFalse();
        }
        JsonNode backend = list(realm.path("clients")).stream()
                .filter(c -> "rfi-portal-backend".equals(c.path("clientId").asText())).findFirst().orElseThrow();
        assertThat(backend.path("secret").asText()).isEqualTo("__RFI_BACKEND_CLIENT_SECRET__");
        String raw = java.nio.file.Files.readString(new File("../keycloak/rfi-realm.template.json").toPath());
        assertThat(raw).contains("__RFI_BACKEND_CLIENT_SECRET__").doesNotContain("secretData").doesNotContain("\"otp\"");
        for (JsonNode c : list(realm.path("clients"))) {
            if (c.has("secret")) {
                assertThat(c.path("secret").asText()).startsWith("__").endsWith("__");
            }
        }
    }

    @Test
    void authenticatorConfigAliasesAreUnique_andAllReferencesResolve() {
        List<String> aliases = list(realm.path("authenticatorConfig")).stream().map(c -> c.path("alias").asText()).toList();
        assertThat(aliases).doesNotHaveDuplicates();
        for (JsonNode f : list(realm.path("authenticationFlows"))) {
            for (JsonNode ex : list(f.path("authenticationExecutions"))) {
                if (ex.has("authenticatorConfig")) {
                    assertThat(aliases).contains(ex.path("authenticatorConfig").asText());
                }
            }
        }
    }

    @Test
    void adminCliIsDeclaredWithoutDirectGrants() {
        JsonNode cli = list(realm.path("clients")).stream().filter(c -> "admin-cli".equals(c.path("clientId").asText()))
                .findFirst().orElseThrow(() -> new AssertionError("admin-cli must be declared explicitly"));
        assertThat(cli.path("publicClient").asBoolean()).isTrue();
        assertThat(cli.path("directAccessGrantsEnabled").asBoolean(true)).isFalse();
        // the SPA client uses the standard flow only
        JsonNode spa = list(realm.path("clients")).stream().filter(c -> "rfi-portal-spa".equals(c.path("clientId").asText()))
                .findFirst().orElseThrow();
        assertThat(spa.path("directAccessGrantsEnabled").asBoolean(true)).isFalse();
    }

    @Test
    void usesTheFirstRfpLoginThemeAndBranding() {
        assertThat(realm.path("loginTheme").asText()).isEqualTo("firstrfp");
        assertThat(realm.path("displayName").asText()).isEqualTo("FirstRFP");
        // plain text/HTML-safe: no markup that could pull in an external resource
        assertThat(realm.path("displayNameHtml").asText()).doesNotContain("<", "http");
        // the theme directory the compose file mounts must exist and be the one the realm names
        assertThat(new File("../keycloak/themes/" + realm.path("loginTheme").asText() + "/login/theme.properties")).isFile();
    }
}
