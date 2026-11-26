package com.rfiportal.notify;

import com.rfiportal.keycloak.KeycloakAdminClient;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mail.javamail.JavaMailSender;

/** Replaces SMTP and Keycloak for every integration test so no test depends on (or logs noise about) either. */
@TestConfiguration(proxyBeanMethods = false)
public class TestNotifyConfig {

    @Bean
    RecordingMailSender mailSender() { return new RecordingMailSender(); }

    /** No integration test talks to a real clamd; the real protocol is covered by ClamAvScannerTest. */
    @Bean
    @Primary
    com.rfiportal.files.FakeVirusScanner fakeVirusScanner() { return new com.rfiportal.files.FakeVirusScanner(); }

    @Bean
    @Primary
    FakeKeycloakAdminClient fakeKeycloakAdminClient() { return new FakeKeycloakAdminClient(); }
}
