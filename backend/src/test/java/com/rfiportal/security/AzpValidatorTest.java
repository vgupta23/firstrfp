package com.rfiportal.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Date;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** The azp (authorized party) check, exercised through a real signature-verifying decoder. */
class AzpValidatorTest {

    static final String ISSUER = "http://localhost:8180/realms/rfi";
    static KeyPair keys;
    static JwtDecoder decoder;

    @BeforeAll
    static void setUp() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        keys = g.generateKeyPair();
        NimbusJwtDecoder d = NimbusJwtDecoder.withPublicKey((RSAPublicKey) keys.getPublic()).build();
        d.setJwtValidator(SecurityConfig.tokenValidator(ISSUER, Set.of("rfi-portal-spa")));
        decoder = d;
    }

    private static String token(String azp, String issuer, long expiresInSeconds) throws Exception {
        JWTClaimsSet.Builder c = new JWTClaimsSet.Builder().subject("u").issuer(issuer)
                .issueTime(Date.from(Instant.now().minusSeconds(5)))
                .expirationTime(Date.from(Instant.now().plusSeconds(expiresInSeconds)));
        if (azp != null) {
            c.claim("azp", azp);
        }
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), c.build());
        jwt.sign(new RSASSASigner(keys.getPrivate()));
        return jwt.serialize();
    }

    @Test
    void acceptsTheSpaClient() throws Exception {
        Jwt jwt = decoder.decode(token("rfi-portal-spa", ISSUER, 300));
        assertThat(jwt.getSubject()).isEqualTo("u");
    }

    @Test
    void rejectsAdminCli_serviceAccount_otherClients_andMissingAzp() throws Exception {
        for (String azp : new String[] {"admin-cli", "rfi-portal-backend", "account", ""}) {
            assertThat(rejected(token(azp, ISSUER, 300))).as("azp=" + azp).isTrue();
        }
        assertThat(rejected(token(null, ISSUER, 300))).as("no azp").isTrue();
    }

    @Test
    void stillEnforcesIssuerAndExpiry() throws Exception {
        assertThat(rejected(token("rfi-portal-spa", "http://evil/realms/rfi", 300))).isTrue();
        assertThat(rejected(token("rfi-portal-spa", ISSUER, -3600))).isTrue();
    }

    @Test
    void allowListIsConfigurable() throws Exception {
        NimbusJwtDecoder d = NimbusJwtDecoder.withPublicKey((RSAPublicKey) keys.getPublic()).build();
        d.setJwtValidator(SecurityConfig.tokenValidator(ISSUER, Set.of("rfi-portal-spa", "other-spa")));
        assertThat(d.decode(token("other-spa", ISSUER, 300))).isNotNull();
    }

    private static boolean rejected(String token) {
        try {
            decoder.decode(token);
            return false;
        } catch (JwtException e) {
            return true;
        }
    }

    // ---- CORS origin normalisation

    @Test
    void originOf_stripsDefaultPorts_keepsOthers() {
        assertThat(SecurityConfig.originOf("https://portal.example.com:443/app")).isEqualTo("https://portal.example.com");
        assertThat(SecurityConfig.originOf("http://portal.example.com:80")).isEqualTo("http://portal.example.com");
        assertThat(SecurityConfig.originOf("http://localhost:5173/x")).isEqualTo("http://localhost:5173");
        assertThat(SecurityConfig.originOf("https://portal.example.com:8443")).isEqualTo("https://portal.example.com:8443");
        assertThat(SecurityConfig.originOf("http://portal.example.com:443")).isEqualTo("http://portal.example.com:443");
        assertThat(SecurityConfig.originOf("HTTPS://Portal.Example.com")).isEqualTo("https://portal.example.com");
    }
}
