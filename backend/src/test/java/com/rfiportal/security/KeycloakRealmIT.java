package com.rfiportal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The imported realm against a real Keycloak (docker compose up -d keycloak mailpit; recreate the container after
 * changing the realm template or the secrets, via scripts/gen-env.sh, so it is re-imported). Drives the real browser login flow over HTTP:
 * set -a; source ../.env; set +a   # KC_IT_* written by scripts/gen-env.sh
 * ./mvnw test -Dtest.excluded.groups=none -Dgroups=keycloak -Dtest=KeycloakRealmIT
 */
@Tag("keycloak")
class KeycloakRealmIT {

    static final String BASE = "http://localhost:8180";
    static final String REALM = BASE + "/admin/realms/rfi";
    // per-install secrets from the environment (scripts/gen-env.sh writes them to .env as KC_IT_*)
    static final String SEED_PASSWORD = System.getenv("KC_IT_SEED_PASSWORD");
    static final String TOTP_BASE32 = System.getenv("KC_IT_TOTP_SECRET_BASE32");
    static final String ADMIN_PASSWORD = System.getenv("KC_IT_ADMIN_PASSWORD");
    /** The raw TOTP secret the realm stores (the bytes behind the base32 string authenticator apps use). */
    static final String DEV_TOTP_SECRET = TOTP_BASE32 == null ? null : new String(base32Decode(TOTP_BASE32), StandardCharsets.US_ASCII);
    static final String REDIRECT = "http://localhost:5173/callback";
    static final ObjectMapper JSON = new ObjectMapper();
    static final HttpClient ADMIN_HTTP = HttpClient.newHttpClient();

    static String adminToken;

    @BeforeAll
    static void waitForKeycloak() {
        assumeTrue(SEED_PASSWORD != null && TOTP_BASE32 != null && ADMIN_PASSWORD != null,
                "KC_IT_SEED_PASSWORD, KC_IT_TOTP_SECRET_BASE32 and KC_IT_ADMIN_PASSWORD are not set: run scripts/gen-env.sh, "
                        + "then `set -a; source .env; set +a` before running the keycloak ITs");
        await().atMost(Duration.ofSeconds(180)).pollInterval(Duration.ofSeconds(2)).ignoreExceptions().until(() -> {
            adminToken = JSON.readTree(post(BASE + "/realms/master/protocol/openid-connect/token",
                    "grant_type=password&client_id=admin-cli&username=admin&password=" + enc(ADMIN_PASSWORD)).body()).path("access_token").asText();
            return !adminToken.isEmpty() && admin("GET", "/").statusCode() == 200;
        });
    }

    // ---- plumbing

    static HttpResponse<String> post(String url, String form) throws Exception {
        return ADMIN_HTTP.send(HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> admin(String method, String path) throws Exception {
        return admin(method, path, null);
    }

    static HttpResponse<String> admin(String method, String path, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(REALM + path))
                .header("Authorization", "Bearer " + adminToken).header("Content-Type", "application/json");
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        return ADMIN_HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static JsonNode adminJson(String path) throws Exception {
        HttpResponse<String> r = admin("GET", path);
        assertThat(r.statusCode()).as(path).isEqualTo(200);
        return JSON.readTree(r.body());
    }

    static byte[] base32Decode(String in) {
        String alphabet = "ABCDEFGHIJKLM" + "NOPQRSTUVWXYZ" + "234567";
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int buffer = 0, bits = 0;
        for (char c : in.replace("=", "").toUpperCase().toCharArray()) {
            buffer = (buffer << 5) | alphabet.indexOf(c);
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }

    static String totp(String secret, long epochSeconds) throws Exception {
        long counter = epochSeconds / 30;
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        byte[] h = mac.doFinal(ByteBuffer.allocate(8).putLong(counter).array());
        int o = h[h.length - 1] & 0xf;
        int bin = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff);
        return String.format("%06d", bin % 1_000_000);
    }

    /** What the browser flow ended in: the authorization code, or the HTML page it stopped at. */
    record Outcome(String code, String page) {
        boolean asksForOtp() { return page != null && page.contains("name=\"otp\""); }
        boolean asksToConfigureTotp() { return page != null && page.contains("kc-totp-settings-form"); }
    }

    private static final Pattern FORM_ACTION = Pattern.compile("<form[^>]*action=\"([^\"]+)\"");

    static Outcome follow(HttpClient client, HttpResponse<String> res) throws Exception {
        if (res.statusCode() == 302) {
            String location = res.headers().firstValue("Location").orElseThrow();
            if (location.startsWith(REDIRECT)) {
                Matcher m = Pattern.compile("[?&]code=([^&]+)").matcher(location);
                return new Outcome(m.find() ? m.group(1) : null, location);
            }
            return follow(client, client.send(HttpRequest.newBuilder(URI.create(location)).GET().build(),
                    HttpResponse.BodyHandlers.ofString()));
        }
        return new Outcome(null, res.body());
    }

    static String actionOf(String html) {
        Matcher m = FORM_ACTION.matcher(html);
        assertThat(m.find()).as("a form in: " + html.substring(0, Math.min(300, html.length()))).isTrue();
        return m.group(1).replace("&amp;", "&");
    }

    static HttpClient browser() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    /** Opens the login page of the SPA client and submits username and password; returns the next step. */
    static Outcome loginWithPassword(HttpClient client, String verifier, String user, String password) throws Exception {
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        String url = BASE + "/realms/rfi/protocol/openid-connect/auth?client_id=rfi-portal-spa&response_type=code"
                + "&scope=openid&state=s&redirect_uri=" + URLEncoder.encode(REDIRECT, StandardCharsets.UTF_8)
                + "&code_challenge=" + challenge + "&code_challenge_method=S256";
        HttpResponse<String> page = client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(page.statusCode()).isEqualTo(200);
        return follow(client, formPost(client, actionOf(page.body()),
                "username=" + enc(user) + "&password=" + enc(password) + "&credentialId="));
    }

    static HttpResponse<String> formPost(HttpClient client, String action, String form) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(action))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
    }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    static Outcome submitOtp(HttpClient client, Outcome otpPage, String code) throws Exception {
        return follow(client, formPost(client, actionOf(otpPage.page()), "otp=" + code + "&login=Sign+In"));
    }

    static JsonNode tokenPayload(String code, String verifier) throws Exception {
        JsonNode t = JSON.readTree(post(BASE + "/realms/rfi/protocol/openid-connect/token",
                "grant_type=authorization_code&client_id=rfi-portal-spa&code=" + code + "&redirect_uri="
                        + enc(REDIRECT) + "&code_verifier=" + verifier).body());
        String jwt = t.path("access_token").asText();
        assertThat(jwt).as("token response: " + t).isNotEmpty();
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private static String verifier() { return UUID.randomUUID().toString() + UUID.randomUUID(); }

    // ---- the realm as Keycloak imported it

    @Test
    void realmSettingsAndFlowAreImported() throws Exception {
        JsonNode realm = adminJson("");
        assertThat(realm.path("browserFlow").asText()).isEqualTo("browser-role-otp");
        assertThat(realm.path("accessTokenLifespan").asInt()).isEqualTo(300);
        assertThat(realm.path("ssoSessionIdleTimeout").asInt()).isEqualTo(1800);
        assertThat(realm.path("ssoSessionMaxLifespan").asInt()).isEqualTo(36000);
        assertThat(realm.path("bruteForceProtected").asBoolean()).isTrue();
        assertThat(realm.path("failureFactor").asInt()).isEqualTo(5);
        assertThat(realm.path("waitIncrementSeconds").asInt()).isEqualTo(60);
        assertThat(realm.path("maxFailureWaitSeconds").asInt()).isEqualTo(900);
        assertThat(realm.path("passwordPolicy").asText()).isEqualTo("length(12) and notUsername");
        assertThat(realm.path("otpPolicyType").asText()).isEqualTo("totp");
        assertThat(realm.path("otpPolicyAlgorithm").asText()).isEqualTo("HmacSHA1");
        assertThat(realm.path("otpPolicyDigits").asInt()).isEqualTo(6);
        assertThat(realm.path("otpPolicyPeriod").asInt()).isEqualTo(30);

        List<String> conditions = new ArrayList<>();
        collectRoleConditions("browser-role-otp", conditions);
        assertThat(conditions).contains("sme_role:false", "legal_role:false", "admin_role:false");
        assertThat(conditions.stream().map(c -> c.split(":")[0])).doesNotContain("vendor_role");
    }

    private static void collectRoleConditions(String flowAlias, List<String> out) throws Exception {
        for (JsonNode ex : adminJson("/authentication/flows/" + enc(flowAlias).replace("+", "%20") + "/executions")) {
            if (ex.path("authenticationFlow").asBoolean()) {
                collectRoleConditions(ex.path("displayName").asText(), out);
            } else if ("conditional-user-role".equals(ex.path("providerId").asText())) {
                JsonNode c = adminJson("/authentication/config/" + ex.path("authenticationConfig").asText()).path("config");
                out.add(c.path("condUserRole").asText() + ":" + c.path("negate").asText());
            }
        }
    }

    @Test
    void seededInternalUsersHaveOtpAndVendorDoesNot() throws Exception {
        for (String name : List.of("sme", "legal", "admin")) {
            assertThat(credentialTypes(name)).as(name).contains("otp", "password");
        }
        assertThat(credentialTypes("vendor")).doesNotContain("otp");
    }

    private static List<String> credentialTypes(String username) throws Exception {
        String id = adminJson("/users?username=" + username + "&exact=true").get(0).path("id").asText();
        List<String> types = new ArrayList<>();
        adminJson("/users/" + id + "/credentials").forEach(c -> types.add(c.path("type").asText()));
        return types;
    }

    @Test
    void directGrantsAreRefused_soTheBrowserFlowOtpCannotBeBypassed() throws Exception {
        JsonNode cli = adminJson("/clients?clientId=admin-cli").get(0);
        assertThat(cli.path("directAccessGrantsEnabled").asBoolean(true)).isFalse();
        for (String client : List.of("admin-cli", "rfi-portal-spa")) {
            for (String user : List.of("sme", "legal", "admin")) {
                HttpResponse<String> r = post(BASE + "/realms/rfi/protocol/openid-connect/token",
                        "grant_type=password&client_id=" + client + "&username=" + user + "&password=" + enc(SEED_PASSWORD));
                assertThat(r.statusCode()).as(client + "/" + user + ": " + r.body()).isGreaterThanOrEqualTo(400);
                assertThat(r.body()).doesNotContain("access_token");
            }
        }
    }

    // ---- the real browser login flow

    @Test
    void smeMustPresentTheSeededTotp_wrongCodeIsRejected() throws Exception {
        HttpClient client = browser();
        String v = verifier();
        Outcome afterPassword = loginWithPassword(client, v, "sme", SEED_PASSWORD);
        assertThat(afterPassword.code()).as("no code before OTP").isNull();
        assertThat(afterPassword.asksForOtp()).isTrue();

        Outcome wrong = submitOtp(client, afterPassword, "000000");
        assertThat(wrong.code()).isNull();
        assertThat(wrong.asksForOtp()).isTrue();

        Outcome ok = submitOtp(client, wrong, totp(DEV_TOTP_SECRET, System.currentTimeMillis() / 1000));
        assertThat(ok.code()).isNotNull();
        JsonNode payload = tokenPayload(ok.code(), v);
        assertThat(payload.path("realm_access").path("roles").toString()).contains("sme_role");
        assertThat(payload.path("exp").asLong() - payload.path("iat").asLong()).isEqualTo(300);
    }

    @Test
    void legalAndAdminAlsoNeedOtp() throws Exception {
        for (String user : List.of("legal", "admin")) {
            HttpClient client = browser();
            String v = verifier();
            Outcome afterPassword = loginWithPassword(client, v, user, SEED_PASSWORD);
            assertThat(afterPassword.asksForOtp()).as(user).isTrue();
            Outcome ok = submitOtp(client, afterPassword, totp(DEV_TOTP_SECRET, System.currentTimeMillis() / 1000));
            assertThat(ok.code()).as(user).isNotNull();
        }
    }

    @Test
    void vendorSignsInWithPasswordOnly() throws Exception {
        HttpClient client = browser();
        String v = verifier();
        Outcome o = loginWithPassword(client, v, "vendor", SEED_PASSWORD);
        assertThat(o.code()).isNotNull();
        assertThat(tokenPayload(o.code(), v).path("realm_access").path("roles").toString()).contains("vendor_role");
    }

    @Test
    void userWithSeveralInternalRolesIsAskedForOtpOnce() throws Exception {
        String name = "it-multi-" + UUID.randomUUID().toString().substring(0, 8);
        String id = createUser(name, "a-long-enough-password-1", true, List.of("legal_role", "admin_role"));
        try {
            HttpClient client = browser();
            String v = verifier();
            Outcome afterPassword = loginWithPassword(client, v, name, "a-long-enough-password-1");
            assertThat(afterPassword.asksForOtp()).isTrue();
            Outcome ok = submitOtp(client, afterPassword, totp(DEV_TOTP_SECRET, System.currentTimeMillis() / 1000));
            assertThat(ok.code()).as("a second OTP prompt would leave no code").isNotNull();
        } finally {
            admin("DELETE", "/users/" + id);
        }
    }

    @Test
    void internalUserWithoutAuthenticatorMustEnrol_notSkipOtp() throws Exception {
        String name = "it-noenrol-" + UUID.randomUUID().toString().substring(0, 8);
        String id = createUser(name, "a-long-enough-password-1", false, List.of("sme_role"));
        try {
            HttpClient client = browser();
            Outcome o = loginWithPassword(client, verifier(), name, "a-long-enough-password-1");
            assertThat(o.code()).as("must not get a code without enrolling").isNull();
            assertThat(o.asksToConfigureTotp()).isTrue();
        } finally {
            admin("DELETE", "/users/" + id);
        }
    }

    @Test
    void passwordPolicyAndBruteForceProtection() throws Exception {
        String name = "it-bf-" + UUID.randomUUID().toString().substring(0, 8);
        String id = createUser(name, "a-long-enough-password-1", false, List.of("vendor_role"));
        try {
            HttpResponse<String> weak = admin("PUT", "/users/" + id + "/reset-password",
                    Map.of("type", "password", "value", "short", "temporary", false));
            assertThat(weak.statusCode()).isEqualTo(400);
            HttpResponse<String> sameAsName = admin("PUT", "/users/" + id + "/reset-password",
                    Map.of("type", "password", "value", name, "temporary", false));
            assertThat(sameAsName.statusCode()).isEqualTo(400); // notUsername

            for (int i = 0; i < 5; i++) {
                assertThat(loginWithPassword(browser(), verifier(), name, "wrong-password-" + i).code()).isNull();
            }
            Outcome locked = loginWithPassword(browser(), verifier(), name, "a-long-enough-password-1");
            assertThat(locked.code()).as("temporarily locked after 5 failures").isNull();
        } finally {
            admin("DELETE", "/users/" + id);
        }
    }

    private static String createUser(String name, String password, boolean withTotp, List<String> roles) throws Exception {
        Map<String, Object> pw = Map.of("type", "password", "value", password, "temporary", false);
        List<Object> creds = new ArrayList<>(List.of(pw));
        if (withTotp) {
            creds.add(Map.of("type", "otp", "userLabel", "it",
                    "secretData", JSON.writeValueAsString(Map.of("value", DEV_TOTP_SECRET)),
                    "credentialData", JSON.writeValueAsString(Map.of("subType", "totp", "digits", 6, "counter", 0,
                            "period", 30, "algorithm", "HmacSHA1"))));
        }
        HttpResponse<String> r = admin("POST", "/users", Map.of("username", name, "email", name + "@example.com",
                "firstName", "It", "lastName", "Test", "enabled", true, "emailVerified", true, "credentials", creds));
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        String id = r.headers().firstValue("Location").orElseThrow().replaceAll(".*/", "");
        List<JsonNode> reps = new ArrayList<>();
        for (String role : roles) {
            reps.add(adminJson("/roles/" + role));
        }
        assertThat(admin("POST", "/users/" + id + "/role-mappings/realm", reps).statusCode()).isEqualTo(204);
        return id;
    }
}
