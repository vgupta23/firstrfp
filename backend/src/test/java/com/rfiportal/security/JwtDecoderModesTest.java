package com.rfiportal.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

/** The two decoder modes of SecurityConfig: explicit jwk-set-uri (containers) and lazy OIDC discovery. */
class JwtDecoderModesTest {

    static final String EXTERNAL_ISSUER = "http://localhost:8180/realms/rfi";
    static HttpServer server;
    static RSAKey key;
    static String base;
    static int discoveryHits = 0;

    @BeforeAll
    static void start() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("k1").generate();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/realms/rfi/protocol/openid-connect/certs",
                ex -> respond(ex, new JWKSet(key.toPublicJWK()).toString()));
        server.createContext("/realms/rfi/.well-known/openid-configuration", ex -> {
            discoveryHits++;
            respond(ex, "{\"issuer\":\"" + base + "/realms/rfi\",\"jwks_uri\":\"" + base
                    + "/realms/rfi/protocol/openid-connect/certs\"}");
        });
        server.start();
    }

    static void respond(com.sun.net.httpserver.HttpExchange ex, String body) throws java.io.IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    @AfterAll
    static void stop() {
        server.stop(0);
    }

    static String token(String issuer, String azp, JWSAlgorithm alg) throws Exception {
        JWTClaimsSet c = new JWTClaimsSet.Builder().subject("u").issuer(issuer).claim("azp", azp)
                .issueTime(Date.from(Instant.now().minusSeconds(5)))
                .expirationTime(Date.from(Instant.now().plusSeconds(300))).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(alg).keyID("k1").build(), c);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    static boolean rejected(JwtDecoder d, String token) {
        try {
            d.decode(token);
            return false;
        } catch (JwtException e) {
            return true;
        }
    }

    // ---- jwk-set-uri mode: keys fetched from the internal URL, iss must be the external issuer

    JwtDecoder jwkMode() {
        return SecurityConfig.jwtDecoder(EXTERNAL_ISSUER, base + "/realms/rfi/protocol/openid-connect/certs",
                List.of("rfi-portal-spa"));
    }

    @Test
    void jwkSetUri_acceptsTokenWithExternalIssuer_withoutDiscovery() throws Exception {
        int before = discoveryHits;
        assertThat(jwkMode().decode(token(EXTERNAL_ISSUER, "rfi-portal-spa", JWSAlgorithm.RS256)).getSubject())
                .isEqualTo("u");
        assertThat(discoveryHits).isEqualTo(before);
    }

    @Test
    void jwkSetUri_stillChecksIssuerAzpAndAlgorithm() throws Exception {
        JwtDecoder d = jwkMode();
        assertThat(rejected(d, token(base + "/realms/rfi", "rfi-portal-spa", JWSAlgorithm.RS256))).as("issuer").isTrue();
        assertThat(rejected(d, token(EXTERNAL_ISSUER, "admin-cli", JWSAlgorithm.RS256))).as("azp").isTrue();
        assertThat(rejected(d, token(EXTERNAL_ISSUER, "rfi-portal-spa", JWSAlgorithm.RS512))).as("alg").isTrue();
    }

    @Test
    void jwkSetUri_isLazy_unreachableKeysFailOnDecodeNotOnConstruction() throws Exception {
        JwtDecoder d = SecurityConfig.jwtDecoder(EXTERNAL_ISSUER, "http://127.0.0.1:1/certs", List.of("rfi-portal-spa"));
        assertThat(rejected(d, token(EXTERNAL_ISSUER, "rfi-portal-spa", JWSAlgorithm.RS256))).isTrue();
    }

    // ---- discovery mode (no jwk-set-uri)

    JwtDecoder discoveryMode() {
        return SecurityConfig.jwtDecoder(base + "/realms/rfi", "", List.of("rfi-portal-spa"));
    }

    @Test
    void discovery_acceptsValidToken_andIsLazy() throws Exception {
        int before = discoveryHits;
        JwtDecoder d = discoveryMode();
        assertThat(discoveryHits).isEqualTo(before);
        assertThat(d.decode(token(base + "/realms/rfi", "rfi-portal-spa", JWSAlgorithm.RS256)).getSubject())
                .isEqualTo("u");
        assertThat(discoveryHits).isGreaterThan(before);
    }

    @Test
    void discovery_pinsRs256_andChecksAzp() throws Exception {
        JwtDecoder d = discoveryMode();
        assertThat(rejected(d, token(base + "/realms/rfi", "rfi-portal-spa", JWSAlgorithm.RS512))).as("alg").isTrue();
        assertThat(rejected(d, token(base + "/realms/rfi", "other", JWSAlgorithm.RS256))).as("azp").isTrue();
    }

    @Test
    void blankJwkSetUriMeansDiscovery() throws Exception {
        JwtDecoder d = SecurityConfig.jwtDecoder(base + "/realms/rfi", "  ", List.of("rfi-portal-spa"));
        assertThat(d.decode(token(base + "/realms/rfi", "rfi-portal-spa", JWSAlgorithm.RS256))).isNotNull();
    }

    @Test
    void rejectsHs256SignedWithPublicKeyBytes_andAlgNone() throws Exception {
        byte[] secret = java.util.Arrays.copyOf(key.toRSAPublicKey().getEncoded(), 64);
        for (String issuer : new String[] {EXTERNAL_ISSUER, base + "/realms/rfi"}) {
            JWTClaimsSet c = new JWTClaimsSet.Builder().subject("u").issuer(issuer).claim("azp", "rfi-portal-spa")
                    .expirationTime(Date.from(Instant.now().plusSeconds(300))).build();
            SignedJWT hs = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("k1").build(), c);
            hs.sign(new com.nimbusds.jose.crypto.MACSigner(secret));
            java.util.Base64.Encoder enc = java.util.Base64.getUrlEncoder().withoutPadding();
            String none = enc.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8)) + "."
                    + enc.encodeToString(c.toString().getBytes(StandardCharsets.UTF_8)) + ".";
            JwtDecoder d = issuer.equals(EXTERNAL_ISSUER) ? jwkMode() : discoveryMode();
            assertThat(rejected(d, hs.serialize())).as("HS256 " + issuer).isTrue();
            assertThat(rejected(d, none)).as("none " + issuer).isTrue();
        }
    }
}
