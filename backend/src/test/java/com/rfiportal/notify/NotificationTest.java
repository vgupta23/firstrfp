package com.rfiportal.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.rfiportal.rfi.WorkflowTestSupport;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.transaction.support.TransactionTemplate;

class NotificationTest extends WorkflowTestSupport {

    @Autowired RecordingMailSender mail;
    @Autowired FakeKeycloakAdminClient keycloak;
    @Autowired ApplicationEventPublisher publisher;
    @Autowired TransactionTemplate tx;

    private ch.qos.logback.classic.Logger serviceLogger;
    private ListAppender<ILoggingEvent> logs;
    private boolean additive;

    @BeforeEach
    void setUp() {
        mail.reset();
        keycloak.reset();
        serviceLogger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(NotificationService.class);
        additive = serviceLogger.isAdditive();
        serviceLogger.setAdditive(false); // expected ERROR logs are asserted, not printed
        logs = new ListAppender<>();
        logs.start();
        serviceLogger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        serviceLogger.detachAppender(logs);
        serviceLogger.setAdditive(additive);
    }

    private String creatorEmail() { return "sub-wf-sme@example.com"; }

    private List<ILoggingEvent> errors() {
        return logs.list.stream().filter(e -> e.getLevel() == Level.ERROR).toList();
    }

    private UUID submitted() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        return id;
    }

    private UUID approved() throws Exception {
        UUID id = submitted();
        act(id, "approve", legal()).andExpect(status().isOk());
        return id;
    }

    private String rfiNumber(UUID id) {
        return jdbc.queryForObject("select rfi_number from rfis where id = ?", String.class, id);
    }

    @Test
    void submit_emailsAllLegalUsers() throws Exception {
        keycloak.setLegalEmails(List.of("l1@example.com", "L1@example.com", "l2@example.com", " ", "l3@example.com"));
        UUID id = submitted();
        assertThat(mail.recipients()).containsExactlyInAnyOrder("l1@example.com", "l2@example.com", "l3@example.com");
        SimpleMailMessage m = mail.sentTo("l1@example.com").get(0);
        assertThat(m.getSubject()).startsWith("[RFI Portal] ").contains(rfiNumber(id));
        assertThat(m.getText()).contains(rfiNumber(id)).contains("Workflow RFI").contains("/rfis/" + id)
                .contains("http://localhost:5173");
        // one message per recipient, never exposing the others
        assertThat(mail.sent()).allSatisfy(x -> assertThat(x.getTo()).hasSize(1));
        assertThat(mail.sent()).allSatisfy(x -> {
            assertThat(x.getCc()).isNull();
            assertThat(x.getBcc()).isNull();
            assertThat(x.getText()).doesNotContain("l2@example.com").doesNotContain("l3@example.com");
        });
    }

    @Test
    void approve_emailsCreator() throws Exception {
        keycloak.setLegalEmails(List.of("l1@example.com"));
        UUID id = approved();
        assertThat(mail.sentTo(creatorEmail())).hasSize(1);
        assertThat(mail.sentTo(creatorEmail()).get(0).getText()).contains("approved").contains("/rfis/" + id);
    }

    @Test
    void return_emailsCreator_withComment() throws Exception {
        UUID id = submitted();
        mail.reset();
        ret(id, legal(), "Please add the budget section").andExpect(status().isOk());
        assertThat(mail.recipients()).containsExactly(creatorEmail());
        assertThat(mail.sent().get(0).getText()).contains("Please add the budget section").contains(rfiNumber(id));
    }

    @Test
    void publish_emailsOnlyQualifiedVendors() throws Exception {
        TestVendor q1 = newVendor("sub-n-q1-" + UUID.randomUUID(), "QUALIFIED");
        TestVendor q2 = newVendor("sub-n-q2-" + UUID.randomUUID(), "QUALIFIED");
        TestVendor registered = newVendor("sub-n-p-" + UUID.randomUUID(), "REGISTERED");
        TestVendor rejected = newVendor("sub-n-r-" + UUID.randomUUID(), "REJECTED");
        UUID id = approved();
        mail.reset();
        act(id, "publish", sme()).andExpect(status().isOk());
        List<String> to = mail.recipients();
        assertThat(to).contains(email(q1), email(q2)).doesNotContain(email(registered), email(rejected))
                .doesNotHaveDuplicates();
        SimpleMailMessage m = mail.sentTo(email(q1)).get(0);
        assertThat(m.getText()).contains("/vendor/rfis/" + id).contains(rfiNumber(id));
        // not leaking other vendors
        assertThat(m.getText()).doesNotContain(email(q2));
    }

    @Test
    void close_emailsOnlyRespondents() throws Exception {
        TestVendor responder = newVendor("sub-n-resp-" + UUID.randomUUID(), "QUALIFIED");
        TestVendor silent = newVendor("sub-n-silent-" + UUID.randomUUID(), "QUALIFIED");
        UUID id = approved();
        act(id, "publish", sme()).andExpect(status().isOk());
        saveResponse(id, responder);
        mail.reset();
        act(id, "close", sme()).andExpect(status().isOk());
        assertThat(mail.recipients()).containsExactly(email(responder));
        assertThat(mail.recipients()).doesNotContain(email(silent));
        assertThat(mail.sent().get(0).getText()).contains("/vendor/rfis/" + id);
    }

    @Test
    void responseSubmitted_confirmsToVendorEveryTime_andEmailsSmeOnlyOnFirstSubmission() throws Exception {
        TestVendor v = newVendor("sub-n-v-" + UUID.randomUUID(), "QUALIFIED");
        UUID id = approved();
        act(id, "publish", sme()).andExpect(status().isOk());
        mail.reset();
        saveResponse(id, v);
        assertThat(mail.recipients()).containsExactlyInAnyOrder(creatorEmail(), email(v));
        assertThat(mail.sentTo(creatorEmail()).get(0).getText()).contains("/rfis/" + id).doesNotContain(email(v));
        assertThat(mail.sentTo(email(v)).get(0).getSubject()).isEqualTo("[RFI Portal] Response received for " + rfiNumber(id));
        mail.reset();
        saveResponse(id, v); // a re-submit confirms again but is not a new response for the SME
        assertThat(mail.recipients()).containsExactly(email(v));
    }

    @Test
    void vendorDecision_emailsThatVendor_withNote() {
        TestVendor v = newVendor("sub-n-dec-" + UUID.randomUUID(), "REGISTERED");
        jdbc.update("update vendors set decision_note = ? where id = ?", "Licence expired", v.vendorId());
        publishInTx(new DomainEvents.VendorRejected(v.vendorId()));
        assertThat(mail.recipients()).containsExactly(email(v));
        assertThat(mail.sent().get(0).getText()).contains("Licence expired").contains("/vendor");
        mail.reset();
        publishInTx(new DomainEvents.VendorQualified(v.vendorId()));
        assertThat(mail.recipients()).containsExactly(email(v));
    }

    @Test
    void smtpDown_workflowStillCommits_andNoException() throws Exception {
        keycloak.setLegalEmails(List.of("l1@example.com"));
        mail.setDown(true);
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select status from rfis where id = ?", String.class, id))
                .isEqualTo("LEGAL_REVIEW");
        assertThat(mail.sent()).isEmpty();
        assertThat(errors()).isNotEmpty();
        assertThat(errors().get(0).getFormattedMessage()).contains("RfiSubmitted").contains(id.toString())
                .doesNotContain("l1@example.com");
    }

    @Test
    void keycloakDown_workflowStillCommits_andIsLogged() throws Exception {
        keycloak.setFailLookups(true);
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select status from rfis where id = ?", String.class, id))
                .isEqualTo("LEGAL_REVIEW");
        assertThat(mail.sent()).isEmpty();
        assertThat(errors()).hasSize(1);
    }

    @Test
    void oneRecipientFailing_doesNotStopTheOthers() throws Exception {
        keycloak.setLegalEmails(List.of("a@example.com", "bad@example.com", "c@example.com"));
        mail.failFor("bad@example.com");
        submitted();
        assertThat(mail.recipients()).containsExactlyInAnyOrder("a@example.com", "c@example.com");
        assertThat(errors()).hasSize(1);
        // the stub's exception message embeds the address: it must reach neither message nor throwable
        assertThat(errors().get(0).getFormattedMessage()).doesNotContain("bad@example.com").contains("RfiSubmitted")
                .contains("MailSendException");
        assertThat(errors().get(0).getThrowableProxy()).isNull();
    }

    @Test
    void invalidRecipientAddress_isSkipped_othersStillSent() throws Exception {
        keycloak.setLegalEmails(List.of("not an address", "ok@example.com"));
        submitted();
        assertThat(mail.recipients()).containsExactly("ok@example.com");
        assertThat(errors()).hasSize(1);
        assertThat(errors().get(0).getFormattedMessage()).doesNotContain("not an address");
    }

    @Test
    void prevet_emailsVendorQualifiedOnce_andNothingWhenAlreadyQualified() throws Exception {
        TestVendor v = newVendor("sub-n-prevet-" + UUID.randomUUID(), "REGISTERED");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/vendors/" + v.vendorId() + "/prevet").with(legal()))
                .andExpect(status().isOk());
        assertThat(mail.recipients()).containsExactly(email(v));
        assertThat(mail.sent().get(0).getSubject()).contains("qualified");
        mail.reset();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/vendors/" + v.vendorId() + "/prevet").with(legal()))
                .andExpect(status().isOk());
        assertThat(mail.sent()).isEmpty();
    }

    @Test
    void rolledBackTransaction_sendsNoMail() {
        TestVendor v = newVendor("sub-n-rb-" + UUID.randomUUID(), "QUALIFIED");
        tx.executeWithoutResult(s -> {
            publisher.publishEvent(new DomainEvents.VendorQualified(v.vendorId()));
            s.setRollbackOnly();
        });
        assertThat(mail.sent()).isEmpty();
        assertThat(errors()).isEmpty();
    }

    @Test
    void unknownRfi_isLoggedNotThrown() {
        publishInTx(new DomainEvents.RfiPublished(UUID.randomUUID()));
        assertThat(mail.sent()).isEmpty();
        assertThat(errors()).hasSize(1);
    }

    // ---- helpers

    private String email(TestVendor v) { return jdbc.queryForObject("select email from users where id = ?", String.class, v.userId()); }

    private void publishInTx(Object event) {
        tx.executeWithoutResult(s -> publisher.publishEvent(event));
    }

    private void saveResponse(UUID rfiId, TestVendor v) throws Exception {
        mvc.perform(put("/api/vendor/rfis/" + rfiId + "/response").with(v.caller())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("answersJson", "{\"q1\":\"hello\"}"))))
                .andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/vendor/rfis/" + rfiId + "/response/submit").with(v.caller()))
                .andExpect(status().isOk());
    }
}
