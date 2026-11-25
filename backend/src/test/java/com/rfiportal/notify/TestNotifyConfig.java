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

    @Bean
    @Primary
    FakeKeycloakAdminClient fakeKeycloakAdminClient() { return new FakeKeycloakAdminClient(); }
}
