package com.rfiportal.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rfiportal.rfi.WorkflowTestSupport;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** The real asynchronous path: the request returns while delivery is still blocked, mail arrives afterwards. */
@TestPropertySource(properties = "rfi.notify.async=true")
class NotificationAsyncTest extends WorkflowTestSupport {

    @Autowired RecordingMailSender mail;
    @Autowired FakeKeycloakAdminClient keycloak;

    @Test
    void slowLookup_doesNotBlockRequest_andMailArrivesOnAnotherThread() throws Exception {
        mail.reset();
        keycloak.reset();
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> deliveryThread = new AtomicReference<>();
        keycloak.setLegalEmails(List.of("async-legal@example.com"));
        keycloak.setBeforeLookup(() -> {
            deliveryThread.set(Thread.currentThread().getName());
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk()); // returns although the lookup is still blocked
        assertThat(mail.sent()).isEmpty();
        release.countDown();
        await().atMost(Duration.ofSeconds(10)).untilAsserted(
                () -> assertThat(mail.recipients()).containsExactly("async-legal@example.com"));
        assertThat(deliveryThread.get()).startsWith("notify-").isNotEqualTo(Thread.currentThread().getName());
    }
}
