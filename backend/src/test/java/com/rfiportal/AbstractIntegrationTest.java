package com.rfiportal;

import com.rfiportal.notify.TestNotifyConfig;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;

import java.security.SecureRandom;
import java.util.Base64;

@SpringBootTest
@Import(TestNotifyConfig.class)
@AutoConfigureMockMvc
public abstract class AbstractIntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16");

    static {
        POSTGRES.start();
    }

    /** A fresh random AES key per test JVM: no key is committed. */
    private static final String CRYPTO_KEY = randomKey();

    private static String randomKey() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return Base64.getEncoder().encodeToString(k);
    }

    @DynamicPropertySource
    static void cryptoKey(DynamicPropertyRegistry registry) {
        registry.add("rfi.crypto.key", () -> CRYPTO_KEY);
        registry.add("keycloak.admin.client-secret", () -> CRYPTO_KEY); // never used: the Keycloak client is faked
    }

    @Autowired
    protected MockMvc mvc;
}
