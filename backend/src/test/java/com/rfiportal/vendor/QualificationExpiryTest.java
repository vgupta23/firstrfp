package com.rfiportal.vendor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.audit.AuditLog;
import com.rfiportal.audit.AuditService;
import com.rfiportal.notify.DomainEvents.DeadlineReminders;
import com.rfiportal.notify.DomainEvents.QualificationExpiring;
import com.rfiportal.notify.DomainEvents.QualificationsExpiring;
import com.rfiportal.notify.DomainEvents.VendorExpired;
import com.rfiportal.notify.FakeKeycloakAdminClient;
import com.rfiportal.notify.RecordingMailSender;
import com.rfiportal.rfi.RfiDeadlineJob;
import com.rfiportal.rfi.WorkflowTestSupport;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@RecordApplicationEvents
class QualificationExpiryTest extends WorkflowTestSupport {

    /** The system clock until a test pins it. */
    static class TestClock extends Clock {
        volatile Instant fixed;

        @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return fixed != null ? fixed : Instant.now(); }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        @Primary
        TestClock testClock() { return new TestClock(); }
    }

    static final byte[] PDF = "%PDF-1.7\n%test document\n".getBytes(StandardCharsets.US_ASCII);
    private static final String ANSWERS = "{\"q1\":\"hello\"}";

    @Autowired TestClock clock;
    @Autowired QualificationExpiryJob job;
    @Autowired RfiDeadlineJob deadlineJob;
    @Autowired AuditService audit;
    @Autowired ApplicationEvents events;
    @Autowired RecordingMailSender mail;
    @Autowired FakeKeycloakAdminClient keycloak;
    @Autowired DataSource dataSource;
    @Autowired VendorService vendorService;

    @BeforeEach
    void reset() {
        clock.fixed = null;
        mail.reset();
        keycloak.reset();
        keycloak.setLegalEmails(List.of("legal-exp@example.com"));
        // only this class sets qualified_until; clear leftovers so job runs only see this test's vendors
        jdbc.update("update vendors set qualified_until = null, expiry_warning_sent_at = null where qualified_until is not null");
    }

    @AfterEach
    void unpin() { clock.fixed = null; }

    private static Clock at(Instant t) { return Clock.fixed(t, ZoneOffset.UTC); }

    private static Instant in(Duration d) { return Instant.now().plus(d).truncatedTo(ChronoUnit.MILLIS); }

    private TestVendor vendor(String status, Instant qualifiedUntil) {
        TestVendor v = newVendor("sub-exp-" + UUID.randomUUID(), status);
        if (qualifiedUntil != null) {
            jdbc.update("update vendors set qualified_until = ? where id = ?", java.sql.Timestamp.from(qualifiedUntil), v.vendorId());
        }
        return v;
    }

    private String statusOf(UUID id) { return jdbc.queryForObject("select status from vendors where id = ?", String.class, id); }

    private Instant col(UUID id, String column) {
        java.sql.Timestamp t = jdbc.queryForObject("select " + column + " from vendors where id = ?", java.sql.Timestamp.class, id);
        return t == null ? null : t.toInstant();
    }

    private String email(TestVendor v) { return users.findById(v.userId()).orElseThrow().getEmail(); }

    private ResultActions qualify(UUID id, String body) throws Exception {
        var req = post("/api/vendors/" + id + "/qualify").with(legal());
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(req);
    }

    private ResultActions prevet(UUID id, String body) throws Exception {
        var req = post("/api/vendors/" + id + "/prevet").with(legal());
        if (body != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(req);
    }

    private List<AuditLog> auditFor(UUID id, String action) {
        return audit.history("VENDOR", id).stream().filter(a -> a.getAction().equals(action)).toList();
    }

    private ResultActions upload(RequestPostProcessor who, String type) throws Exception {
        return mvc.perform(multipart("/api/vendor/documents")
                .file(new MockMultipartFile("file", "doc.pdf", "application/pdf", PDF)).param("type", type).with(who));
    }

    // ---- qualify / prevet

    @Test
    void qualifyDefaultsToTwelveMonths() throws Exception {
        clock.fixed = Instant.parse("2027-06-15T10:00:00Z");
        TestVendor v = vendor("DOCS_SUBMITTED", null);
        qualify(v.vendorId(), null).andExpect(status().isOk())
                .andExpect(jsonPath("$.qualifiedUntil").value("2028-06-15T10:00:00Z"));
        // calendar months in UTC, not 365 days (2028 is a leap year)
        assertThat(col(v.vendorId(), "qualified_until")).isEqualTo(Instant.parse("2028-06-15T10:00:00Z"));
        assertThat(auditFor(v.vendorId(), "VENDOR_QUALIFIED").get(0).getDetail())
                .containsEntry("qualifiedUntil", "2028-06-15T10:00:00Z");
    }

    @Test
    void qualifyWithExplicitDate_andValidation() throws Exception {
        TestVendor v = vendor("DOCS_SUBMITTED", null);
        Instant until = in(Duration.ofDays(100));
        qualify(v.vendorId(), "{\"note\":\"ok\",\"qualifiedUntil\":\"" + until + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.qualifiedUntil").value(until.toString()));
        assertThat(col(v.vendorId(), "qualified_until")).isEqualTo(until);

        TestVendor w = vendor("DOCS_SUBMITTED", null);
        qualify(w.vendorId(), "{\"qualifiedUntil\":\"" + in(Duration.ofDays(-1)) + "\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Qualified until must be in the future"));
        qualify(w.vendorId(), "{\"qualifiedUntil\":\"" + in(Duration.ofDays(5 * 366 + 2)) + "\"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Qualified until can be at most 5 years ahead"));
        qualify(w.vendorId(), "{\"qualifiedUntil\":\"not-a-date\"}").andExpect(status().isBadRequest());
        assertThat(statusOf(w.vendorId())).isEqualTo("DOCS_SUBMITTED");
        // exactly 5 years is allowed
        clock.fixed = Instant.parse("2027-06-15T10:00:00Z");
        qualify(w.vendorId(), "{\"qualifiedUntil\":\"2032-06-15T10:00:00Z\"}").andExpect(status().isOk());
    }

    @Test
    void prevetSetsQualifiedUntil_andResetsExpiryState() throws Exception {
        TestVendor v = vendor("EXPIRED", null);
        jdbc.update("update vendors set expired_at = now() - interval '2 days', expiry_warning_sent_at = now() - interval '40 days' where id = ?", v.vendorId());
        prevet(v.vendorId(), null).andExpect(status().isOk());
        Instant q = col(v.vendorId(), "qualified_until");
        assertThat(q).isAfter(Instant.now().plus(Duration.ofDays(360))).isBefore(Instant.now().plus(Duration.ofDays(367)));
        assertThat(col(v.vendorId(), "expired_at")).isNull();
        assertThat(col(v.vendorId(), "expiry_warning_sent_at")).isNull();
        assertThat(statusOf(v.vendorId())).isEqualTo("QUALIFIED");

        TestVendor w = vendor("REGISTERED", null);
        Instant until = in(Duration.ofDays(200));
        prevet(w.vendorId(), "{\"qualifiedUntil\":\"" + until + "\"}").andExpect(status().isOk());
        assertThat(col(w.vendorId(), "qualified_until")).isEqualTo(until);
        assertThat(auditFor(w.vendorId(), "VENDOR_PREVETTED").get(0).getDetail()).containsEntry("qualifiedUntil", until.toString());
        prevet(w.vendorId(), "{\"qualifiedUntil\":\"" + in(Duration.ofDays(-3)) + "\"}").andExpect(status().isBadRequest());
    }

    @Test
    void staffSeesQualifiedUntilAndExpiredAt() throws Exception {
        Instant until = in(Duration.ofDays(10));
        TestVendor v = vendor("QUALIFIED", until);
        mvc.perform(get("/api/vendors").param("status", "QUALIFIED").with(legal())).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='" + v.vendorId() + "')].qualifiedUntil").value(until.toString()));
        mvc.perform(get("/api/vendors/" + v.vendorId()).with(legal())).andExpect(status().isOk())
                .andExpect(jsonPath("$.qualifiedUntil").value(until.toString()));
        mvc.perform(get("/api/vendor/profile").with(v.caller())).andExpect(status().isOk())
                .andExpect(jsonPath("$.qualifiedUntil").value(until.toString()));
    }

    // ---- warning

    @Test
    void warningSentOnceAt30Days_vendorAndLegalBatch() throws Exception {
        TestVendor a = vendor("QUALIFIED", in(Duration.ofDays(20)));
        TestVendor b = vendor("QUALIFIED", in(Duration.ofDays(60)));
        TestVendor c = vendor("QUALIFIED", in(Duration.ofDays(29)));
        Instant now = Instant.now();

        job.run(at(now));
        job.run(at(now)); // idempotent

        assertThat(col(a.vendorId(), "expiry_warning_sent_at")).isNotNull();
        assertThat(col(c.vendorId(), "expiry_warning_sent_at")).isNotNull();
        assertThat(col(b.vendorId(), "expiry_warning_sent_at")).isNull();
        assertThat(events.stream(QualificationExpiring.class).map(QualificationExpiring::vendorId).toList())
                .containsExactlyInAnyOrder(a.vendorId(), c.vendorId());
        List<QualificationsExpiring> batches = events.stream(QualificationsExpiring.class).toList();
        assertThat(batches).hasSize(1);
        assertThat(batches.get(0).vendorIds()).containsExactlyInAnyOrder(a.vendorId(), c.vendorId());

        List<SimpleMailMessage> legalMail = mail.sentTo("legal-exp@example.com");
        assertThat(legalMail).hasSize(1);
        assertThat(legalMail.get(0).getSubject()).isEqualTo("[RFI Portal] 2 vendor qualification(s) expiring soon");
        String body = legalMail.get(0).getText();
        assertThat(body).contains("Co " + users.findById(a.userId()).orElseThrow().getKeycloakSub())
                .contains("Co " + users.findById(c.userId()).orElseThrow().getKeycloakSub())
                .contains(col(a.vendorId(), "qualified_until").toString().substring(0, 10))
                .contains("/vendors")
                .doesNotContain(users.findById(b.userId()).orElseThrow().getKeycloakSub());

        List<SimpleMailMessage> toA = mail.sentTo(email(a));
        assertThat(toA).hasSize(1);
        String date = col(a.vendorId(), "qualified_until").atZone(ZoneOffset.UTC).toLocalDate().toString();
        assertThat(toA.get(0).getSubject()).isEqualTo("[RFI Portal] Your qualification expires on " + date);
        assertThat(toA.get(0).getText()).contains("NDA").contains("credit");
        assertThat(mail.sentTo(email(c))).hasSize(1);
        assertThat(mail.sentTo(email(b))).isEmpty();
        assertThat(mail.sent()).hasSize(3);
    }

    @Test
    void requalifyingResetsTheWarning() throws Exception {
        TestVendor a = vendor("QUALIFIED", in(Duration.ofDays(5)));
        job.run(at(Instant.now()));
        assertThat(col(a.vendorId(), "expiry_warning_sent_at")).isNotNull();
        qualify(a.vendorId(), "{\"qualifiedUntil\":\"" + in(Duration.ofDays(15)) + "\"}").andExpect(status().isOk());
        assertThat(col(a.vendorId(), "expiry_warning_sent_at")).isNull();
        mail.reset();
        job.run(at(Instant.now()));
        assertThat(mail.sentTo(email(a))).hasSize(1);
    }

    // ---- expiry

    @Test
    void jobRunTwice_expiresOnce_auditedAndEmailed() throws Exception {
        TestVendor v = vendor("QUALIFIED", in(Duration.ofHours(-2)));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        job.run(at(now));
        job.run(at(now));

        assertThat(statusOf(v.vendorId())).isEqualTo("EXPIRED");
        assertThat(col(v.vendorId(), "expired_at")).isEqualTo(now);
        List<AuditLog> entries = auditFor(v.vendorId(), "VENDOR_EXPIRED");
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).getActorId()).isNull();
        assertThat(entries.get(0).getDetail()).containsEntry("actor", "system").containsEntry("from", "QUALIFIED")
                .containsEntry("to", "EXPIRED");
        assertThat(events.stream(VendorExpired.class).filter(e -> e.vendorId().equals(v.vendorId())).count()).isEqualTo(1);
        List<SimpleMailMessage> sent = mail.sentTo(email(v));
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getSubject()).isEqualTo("[RFI Portal] Your qualification has expired");
        assertThat(sent.get(0).getText()).contains("NDA").contains("credit-check").contains("Active RFIs")
                .contains("remain visible");
        assertThat(vendorService.isQualified(v.userId())).isFalse();
    }

    @Test
    void expiredVendorWarnedBeforeIsNotWarnedAgainAndNotQualifiedAgain() throws Exception {
        TestVendor v = vendor("QUALIFIED", in(Duration.ofDays(3)));
        job.run(at(Instant.now()));
        assertThat(mail.sentTo(email(v))).hasSize(1);
        job.run(at(Instant.now().plus(Duration.ofDays(4))));
        assertThat(statusOf(v.vendorId())).isEqualTo("EXPIRED");
        assertThat(mail.sentTo(email(v))).hasSize(2); // warning + expiry, no second warning
    }

    @Test
    void lockHeld_runIsSkipped() throws Exception {
        TestVendor v = vendor("QUALIFIED", in(Duration.ofHours(-1)));
        try (Connection c = dataSource.getConnection()) {
            try (var st = c.prepareStatement("select pg_advisory_lock(?)")) {
                st.setLong(1, QualificationExpiryJob.LOCK_KEY);
                st.execute();
            }
            try {
                job.run(at(Instant.now()));
                assertThat(statusOf(v.vendorId())).isEqualTo("QUALIFIED");
            } finally {
                try (var st = c.prepareStatement("select pg_advisory_unlock(?)")) {
                    st.setLong(1, QualificationExpiryJob.LOCK_KEY);
                    st.execute();
                }
            }
        }
        job.run(at(Instant.now()));
        assertThat(statusOf(v.vendorId())).isEqualTo("EXPIRED");
    }

    @Test
    void oneVendorFailing_doesNotStopTheOthers_andLogsNoAddress() throws Exception {
        TestVendor bad = vendor("QUALIFIED", in(Duration.ofHours(-3)));
        TestVendor good = vendor("QUALIFIED", in(Duration.ofHours(-2)));
        jdbc.execute("create or replace function qe_fail() returns trigger as $$ begin "
                + "if new.id = '" + bad.vendorId() + "'::uuid and new.status = 'EXPIRED' then raise exception 'boom'; end if; "
                + "return new; end $$ language plpgsql");
        jdbc.execute("create trigger qe_fail_trg before update on vendors for each row execute function qe_fail()");
        Logger logger = (Logger) org.slf4j.LoggerFactory.getLogger(QualificationExpiryJob.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        logger.setAdditive(false); // keep the expected error out of the test console
        try {
            job.run(at(Instant.now()));
        } finally {
            logger.setAdditive(true);
            logger.detachAppender(appender);
            jdbc.execute("drop trigger qe_fail_trg on vendors");
            jdbc.execute("drop function qe_fail()");
        }
        assertThat(statusOf(bad.vendorId())).isEqualTo("QUALIFIED");
        assertThat(statusOf(good.vendorId())).isEqualTo("EXPIRED");
        assertThat(appender.list).isNotEmpty();
        assertThat(appender.list).allSatisfy(e -> assertThat(e.getFormattedMessage())
                .doesNotContain("@").doesNotContain("boom").doesNotContain("Exception:"));
        assertThat(mail.sentTo(email(bad))).isEmpty();
        assertThat(mail.sentTo(email(good))).hasSize(1);
        // a later run retries the failed vendor
        job.run(at(Instant.now()));
        assertThat(statusOf(bad.vendorId())).isEqualTo("EXPIRED");
    }

    // ---- behaviour after expiry

    private UUID publishedRfiClosing(Instant closeAt) throws Exception {
        String res = mvc.perform(post("/api/rfis").with(sme()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Expiry RFI\",\"description\":\"d\",\"closeAt\":\"" + closeAt + "\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(json.readTree(res).get("id").asText());
        putSurvey(id, sme(), SURVEY).andExpect(status().isOk());
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "approve", legal()).andExpect(status().isOk());
        act(id, "publish", sme()).andExpect(status().isOk());
        return id;
    }

    private ResultActions save(UUID rfi, RequestPostProcessor who) throws Exception {
        return mvc.perform(put("/api/vendor/rfis/" + rfi + "/response").with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("answersJson", ANSWERS))));
    }

    private void assertNoAccess(UUID rfi, TestVendor v) throws Exception {
        mvc.perform(get("/api/vendor/rfis").with(v.caller())).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        mvc.perform(get("/api/vendor/rfis/" + rfi).with(v.caller())).andExpect(status().isNotFound());
        save(rfi, v.caller()).andExpect(status().isNotFound());
        mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/submit").with(v.caller())).andExpect(status().isNotFound());
        mvc.perform(post("/api/vendor/rfis/" + rfi + "/clarifications").with(v.caller()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"Why?\"}")).andExpect(status().isNotFound());
        mvc.perform(get("/api/vendor/rfis/" + rfi + "/clarifications").with(v.caller())).andExpect(status().isNotFound());
    }

    @Test
    void expiredVendorLosesAccessToActiveRfis_butKeepsSubmittedResponses() throws Exception {
        UUID rfi = publishedRfiClosing(in(Duration.ofDays(30)));
        TestVendor v = vendor("QUALIFIED", in(Duration.ofDays(30)));
        save(rfi, v.caller()).andExpect(status().isOk());
        mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/submit").with(v.caller())).andExpect(status().isOk());

        jdbc.update("update vendors set qualified_until = ? where id = ?", java.sql.Timestamp.from(in(Duration.ofMinutes(-5))), v.vendorId());
        job.run(at(Instant.now()));
        assertThat(statusOf(v.vendorId())).isEqualTo("EXPIRED");

        assertNoAccess(rfi, v);
        mvc.perform(get("/api/vendor/responses/" + rfi).with(v.caller())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"));
        mvc.perform(get("/api/rfis/" + rfi + "/responses").with(sme())).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.vendorId=='" + v.vendorId() + "')]").isNotEmpty());
    }

    @Test
    void nowAfterQualifiedUntilBeforeJob_treatedAsNotQualified() throws Exception {
        UUID rfi = publishedRfiClosing(in(Duration.ofDays(30)));
        TestVendor v = vendor("QUALIFIED", in(Duration.ofDays(30)));
        save(rfi, v.caller()).andExpect(status().isOk());
        mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/submit").with(v.caller())).andExpect(status().isOk());
        jdbc.update("update vendors set qualified_until = ? where id = ?", java.sql.Timestamp.from(in(Duration.ofSeconds(-1))), v.vendorId());

        assertThat(statusOf(v.vendorId())).isEqualTo("QUALIFIED"); // the job has not run
        assertThat(vendorService.isQualified(v.userId())).isFalse();
        assertNoAccess(rfi, v);
        mvc.perform(get("/api/vendor/responses/" + rfi).with(v.caller())).andExpect(status().isOk());

        // staff-only recipients / reminders ignore it as well
        mail.reset();
        UUID soon = publishedRfiClosing(in(Duration.ofDays(2)));
        assertThat(mail.sentTo(email(v))).isEmpty(); // publish email went to active vendors only
        deadlineJob.run(at(Instant.now()));
        assertThat(events.stream(DeadlineReminders.class).filter(e -> e.rfiId().equals(soon))
                .flatMap(e -> e.vendorIds().stream()).toList()).doesNotContain(v.vendorId());
        assertThat(mail.sentTo(email(v))).isEmpty();
    }

    @Test
    void remindersGoToActiveQualifiedVendorsOnly() throws Exception {
        TestVendor active = vendor("QUALIFIED", in(Duration.ofDays(300)));
        TestVendor legacy = vendor("QUALIFIED", null); // pre-vetted before expiry existed: never expires
        TestVendor expired = vendor("EXPIRED", null);
        UUID rfi = publishedRfiClosing(in(Duration.ofDays(2)));
        deadlineJob.run(at(Instant.now()));
        List<UUID> reminded = events.stream(DeadlineReminders.class).filter(e -> e.rfiId().equals(rfi))
                .flatMap(e -> e.vendorIds().stream()).toList();
        assertThat(reminded).contains(active.vendorId(), legacy.vendorId()).doesNotContain(expired.vendorId());
    }

    // ---- uploads

    @Test
    void qualifiedVendorCannotUploadNdaOrCredit_butCanUploadOther() throws Exception {
        TestVendor v = vendor("QUALIFIED", in(Duration.ofDays(100)));
        String msg = "Your qualification is active; upload new documents after it expires or when Legal asks you to";
        upload(v.caller(), "NDA").andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(msg));
        upload(v.caller(), "CREDIT_CHECK").andExpect(status().isConflict()).andExpect(jsonPath("$.message").value(msg));
        assertThat(jdbc.queryForObject("select count(*) from vendor_documents where vendor_id = ?", Integer.class, v.vendorId())).isZero();
        upload(v.caller(), "OTHER").andExpect(status().isCreated());
        assertThat(statusOf(v.vendorId())).isEqualTo("QUALIFIED");
        // a legacy QUALIFIED vendor without a date is "active" too
        TestVendor legacy = vendor("QUALIFIED", null);
        upload(legacy.caller(), "NDA").andExpect(status().isConflict());
    }

    @Test
    void overdueQualifiedVendor_uploadIsTreatedAsExpired() throws Exception {
        TestVendor v = vendor("QUALIFIED", in(Duration.ofMinutes(-1)));
        upload(v.caller(), "NDA").andExpect(status().isCreated());
        assertThat(statusOf(v.vendorId())).isEqualTo("EXPIRED");
        assertThat(auditFor(v.vendorId(), "VENDOR_EXPIRED")).hasSize(1);
        upload(v.caller(), "CREDIT_CHECK").andExpect(status().isCreated());
        assertThat(statusOf(v.vendorId())).isEqualTo("DOCS_SUBMITTED");
    }

    private void oldDoc(UUID vendorId, String type, Instant uploadedAt) {
        jdbc.update("insert into vendor_documents (id, vendor_id, doc_type, file_name, storage_path, content_type, size_bytes, uploaded_at) "
                + "values (?,?,?,?,?,?,?,?)", UUID.randomUUID(), vendorId, type, "old.pdf", "missing/old.pdf", "application/pdf", 10L,
                java.sql.Timestamp.from(uploadedAt));
    }

    @Test
    void reupload_movesExpiredToDocsSubmitted_onlyWithPostExpiryNdaAndCredit() throws Exception {
        TestVendor v = vendor("EXPIRED", null);
        jdbc.update("update vendors set expired_at = ? where id = ?", java.sql.Timestamp.from(in(Duration.ofDays(-10))), v.vendorId());
        oldDoc(v.vendorId(), "NDA", in(Duration.ofDays(-200)));
        oldDoc(v.vendorId(), "CREDIT_CHECK", in(Duration.ofDays(-200)));

        upload(v.caller(), "OTHER").andExpect(status().isCreated());
        assertThat(statusOf(v.vendorId())).isEqualTo("EXPIRED"); // old docs + OTHER do not skip re-vetting
        upload(v.caller(), "NDA").andExpect(status().isCreated());
        assertThat(statusOf(v.vendorId())).isEqualTo("EXPIRED"); // credit check still pre-expiry
        upload(v.caller(), "OTHER").andExpect(status().isCreated());
        assertThat(statusOf(v.vendorId())).isEqualTo("EXPIRED");
        upload(v.caller(), "CREDIT_CHECK").andExpect(status().isCreated());
        assertThat(statusOf(v.vendorId())).isEqualTo("DOCS_SUBMITTED");
        assertThat(auditFor(v.vendorId(), "VENDOR_DOCS_SUBMITTED").get(0).getDetail())
                .containsEntry("from", "EXPIRED").containsEntry("to", "DOCS_SUBMITTED");

        // Legal can now re-qualify (existing rule), which sets a fresh date and clears expiredAt
        qualify(v.vendorId(), null).andExpect(status().isOk());
        assertThat(col(v.vendorId(), "expired_at")).isNull();
        assertThat(col(v.vendorId(), "qualified_until")).isAfter(Instant.now().plus(Duration.ofDays(360)));
    }

    @Test
    void expiredVendorCannotBeQualifiedWithoutDocs() throws Exception {
        TestVendor v = vendor("EXPIRED", null);
        qualify(v.vendorId(), null).andExpect(status().isConflict());
    }

    @Test
    void everyUploadIsAudited() throws Exception {
        TestVendor v = vendor("REGISTERED", null);
        upload(v.caller(), "NDA").andExpect(status().isCreated());
        upload(v.caller(), "OTHER").andExpect(status().isCreated());
        List<AuditLog> entries = auditFor(v.vendorId(), "VENDOR_DOCUMENT_UPLOADED");
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).getActorId()).isEqualTo(v.userId());
        assertThat(entries.get(0).getDetail()).containsEntry("type", "NDA").containsEntry("fileName", "doc.pdf")
                .containsEntry("sizeBytes", PDF.length);
        assertThat(entries.get(1).getDetail()).containsEntry("type", "OTHER");
    }
}
