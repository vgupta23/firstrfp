package com.rfiportal.rfi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rfiportal.audit.AuditLog;
import com.rfiportal.audit.AuditService;
import com.rfiportal.notify.DomainEvents.DeadlineReminders;
import com.rfiportal.notify.DomainEvents.RfiClosed;
import com.rfiportal.notify.RecordingMailSender;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@RecordApplicationEvents
class RfiDeadlineTest extends WorkflowTestSupport {

    @Autowired RfiDeadlineJob job;
    @Autowired AuditService audit;
    @Autowired ApplicationEvents events;
    @Autowired RecordingMailSender mail;
    @Autowired DataSource dataSource;
    @Autowired com.rfiportal.notify.NotificationService notifications;

    @BeforeEach
    void reset() { mail.reset(); }

    private static Instant in(Duration d) { return Instant.now().plus(d).truncatedTo(ChronoUnit.MILLIS); }

    private static final java.util.concurrent.atomic.AtomicInteger SLOT = new java.util.concurrent.atomic.AtomicInteger();

    /** Deadlines far apart (the DB is shared) so one test's job runs never touch another test's RFIs. */
    private static Instant uniqueClose() { return in(Duration.ofDays(100L + 10L * SLOT.incrementAndGet())); }

    private static Clock at(Instant t) { return Clock.fixed(t, ZoneOffset.UTC); }

    private UUID created(Instant closeAt) throws Exception {
        return createdBy(closeAt, sme());
    }

    private UUID createdBy(Instant closeAt, RequestPostProcessor who) throws Exception {
        String body = closeAt == null ? "{\"title\":\"Deadline RFI\"}"
                : "{\"title\":\"Deadline RFI\",\"closeAt\":\"" + closeAt + "\"}";
        String res = mvc.perform(post("/api/rfis").with(who).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(json.readTree(res).get("id").asText());
        putSurvey(id, who, SURVEY).andExpect(status().isOk());
        return id;
    }

    private UUID approvedRfi(Instant closeAt) throws Exception {
        UUID id = created(closeAt);
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "approve", legal()).andExpect(status().isOk());
        return id;
    }

    private UUID published(Instant closeAt) throws Exception {
        UUID id = approvedRfi(closeAt);
        act(id, "publish", sme()).andExpect(status().isOk());
        return id;
    }

    private ResultActions deadline(UUID id, RequestPostProcessor who, Instant closeAt) throws Exception {
        return mvc.perform(put("/api/rfis/" + id + "/deadline").with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("closeAt", closeAt.toString()))));
    }

    private ResultActions extend(UUID id, RequestPostProcessor who, Instant closeAt) throws Exception {
        return mvc.perform(post("/api/rfis/" + id + "/extend").with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("closeAt", closeAt.toString()))));
    }

    private String statusOf(UUID id) {
        return jdbc.queryForObject("select status from rfis where id = ?", String.class, id);
    }

    private int logRows(UUID id) {
        return jdbc.queryForObject("select count(*) from reminder_log where rfi_id = ?", Integer.class, id);
    }

    private long remindersFor(UUID rfi, UUID vendor, String kind) {
        return events.stream(DeadlineReminders.class)
                .filter(e -> e.rfiId().equals(rfi) && e.kind().equals(kind))
                .flatMap(e -> e.vendorIds().stream()).filter(vendor::equals).count();
    }

    private String email(TestVendor v) { return users.findById(v.userId()).orElseThrow().getEmail(); }

    private TestVendor qualified() { return newVendor("sub-dl-" + UUID.randomUUID(), "QUALIFIED"); }

    // ---- publish requires a future deadline

    @Test
    void publishWithoutCloseAt_400() throws Exception {
        UUID id = approvedRfi(null);
        act(id, "publish", sme()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A response deadline in the future is required to publish"));
        assertThat(statusOf(id)).isEqualTo("APPROVED");
        assertThat(audit.history("RFI", id)).extracting(AuditLog::getAction).doesNotContain("RFI_PUBLISHED");
    }

    @Test
    void publishWithPastCloseAt_400() throws Exception {
        UUID id = approvedRfi(in(Duration.ofDays(-1)));
        act(id, "publish", sme()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A response deadline in the future is required to publish"));
        assertThat(statusOf(id)).isEqualTo("APPROVED");
    }

    // ---- set deadline

    @Test
    void setDeadline_allowedInDraftReviewApproved_ownerSmeOrLegal_andApprovedStaysApproved() throws Exception {
        UUID id = created(null);
        Instant d1 = in(Duration.ofDays(5));
        deadline(id, sme(), d1).andExpect(status().isOk());
        act(id, "submit", sme()).andExpect(status().isOk());
        Instant d2 = in(Duration.ofDays(6));
        deadline(id, legal(), d2).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LEGAL_REVIEW"));
        act(id, "approve", legal()).andExpect(status().isOk());
        Instant d3 = in(Duration.ofDays(7));
        deadline(id, sme(), d3).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.closeAt").value(d3.toString()));
        assertThat(statusOf(id)).isEqualTo("APPROVED");
        assertThat(jdbc.queryForObject("select count(*) from rfi_versions where rfi_id = ?", Integer.class, id)).isEqualTo(1);

        List<AuditLog> sets = audit.history("RFI", id).stream().filter(a -> a.getAction().equals("RFI_DEADLINE_SET")).toList();
        assertThat(sets).hasSize(3);
        assertThat(sets.get(0).getDetail()).containsEntry("to", d1.toString()).containsEntry("from", null);
        assertThat(sets.get(2).getDetail()).containsEntry("from", d2.toString()).containsEntry("to", d3.toString());
    }

    @Test
    void setDeadline_rejectsOthersPastAndWrongStatus() throws Exception {
        UUID id = created(null);
        Instant future = in(Duration.ofDays(5));
        deadline(id, otherSme(), future).andExpect(status().isForbidden());
        deadline(id, admin(), future).andExpect(status().isForbidden());
        deadline(id, as("sub-wf-vendor", "vendor_role"), future).andExpect(status().isForbidden());
        deadline(id, sme(), in(Duration.ofDays(-1))).andExpect(status().isBadRequest());
        mvc.perform(put("/api/rfis/" + id + "/deadline").with(sme()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "approve", legal()).andExpect(status().isOk());
        deadline(id, sme(), future).andExpect(status().isOk());
        act(id, "publish", sme()).andExpect(status().isOk());
        deadline(id, sme(), future.plusSeconds(1)).andExpect(status().isConflict());
        act(id, "close", sme()).andExpect(status().isOk());
        deadline(id, sme(), future.plusSeconds(1)).andExpect(status().isConflict());
    }

    // ---- extend

    @Test
    void extendMovesDeadline_andRejectsEarlierDate() throws Exception {
        Instant close = uniqueClose();
        UUID id = published(close);
        TestVendor v = qualified();

        job.run(at(close.minus(Duration.ofDays(2)))); // 3D reminder goes out
        assertThat(logRows(id)).isPositive();

        extend(id, sme(), close).andExpect(status().isBadRequest()); // not later
        extend(id, sme(), close.minusSeconds(60)).andExpect(status().isBadRequest());
        extend(id, otherSme(), close.plus(Duration.ofDays(1))).andExpect(status().isForbidden());
        extend(id, legal(), close.plus(Duration.ofDays(1))).andExpect(status().isForbidden());
        assertThat(logRows(id)).isPositive();

        Instant later = close.plus(Duration.ofDays(5));
        extend(id, sme(), later).andExpect(status().isOk()).andExpect(jsonPath("$.closeAt").value(later.toString()));
        assertThat(logRows(id)).isZero();
        AuditLog a = audit.history("RFI", id).stream().filter(x -> x.getAction().equals("RFI_DEADLINE_EXTENDED"))
                .findFirst().orElseThrow();
        assertThat(a.getDetail()).containsEntry("from", close.toString()).containsEntry("to", later.toString());

        mail.reset();
        job.run(at(later.minus(Duration.ofDays(2)))); // reminders can fire again for the new window
        assertThat(remindersFor(id, v.vendorId(), "3D")).isEqualTo(2);
        assertThat(mail.sentTo(email(v))).hasSize(1);
    }

    @Test
    void extend_requiresPublished_andFutureDate() throws Exception {
        UUID approved = approvedRfi(in(Duration.ofDays(5)));
        extend(approved, sme(), in(Duration.ofDays(9))).andExpect(status().isConflict());
        UUID pub = published(in(Duration.ofDays(5)));
        act(pub, "close", sme()).andExpect(status().isOk());
        extend(pub, sme(), in(Duration.ofDays(9))).andExpect(status().isConflict());
    }

    // ---- job: auto-close

    @Test
    void jobClosesExpiredRfi_andAudits() throws Exception {
        Instant close = uniqueClose();
        UUID id = published(close);
        job.run(at(close.minusSeconds(1)));
        assertThat(statusOf(id)).isEqualTo("PUBLISHED");

        Instant now = close.plusSeconds(1);
        job.run(at(now));
        assertThat(statusOf(id)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("select closed_at from rfis where id = ?", java.sql.Timestamp.class, id).toInstant())
                .isEqualTo(now);
        AuditLog closed = audit.history("RFI", id).stream().filter(a -> a.getAction().equals("RFI_CLOSED"))
                .findFirst().orElseThrow();
        assertThat(closed.getActorId()).isNull();
        assertThat(closed.getDetail()).containsEntry("from", "PUBLISHED").containsEntry("to", "CLOSED")
                .containsEntry("actor", "system");
        assertThat(events.stream(RfiClosed.class).filter(e -> e.rfiId().equals(id))).hasSize(1);

        job.run(at(now.plusSeconds(60))); // idempotent
        assertThat(events.stream(RfiClosed.class).filter(e -> e.rfiId().equals(id))).hasSize(1);
    }

    @Test
    void oneRfiFailingToClose_doesNotStopTheOthers() throws Exception {
        Instant close = uniqueClose();
        UUID bad = published(close);
        UUID good = published(close);
        jdbc.execute("create or replace function fail_close_audit() returns trigger as $$ begin "
                + "if new.entity_id = '" + bad + "' and new.action = 'RFI_CLOSED' then raise exception 'boom'; end if; "
                + "return new; end $$ language plpgsql");
        jdbc.execute("create trigger fail_close_audit_t before insert on audit_log for each row execute function fail_close_audit()");
        ch.qos.logback.classic.Logger jobLogger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(RfiDeadlineJob.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logs =
                new ch.qos.logback.core.read.ListAppender<>();
        logs.start();
        jobLogger.addAppender(logs);
        jobLogger.setAdditive(false); // the expected ERROR is asserted, not printed
        try {
            job.run(at(close.plusSeconds(1)));
        } finally {
            jobLogger.detachAppender(logs);
            jobLogger.setAdditive(true);
            jdbc.execute("drop trigger fail_close_audit_t on audit_log");
            jdbc.execute("drop function fail_close_audit()");
        }
        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getFormattedMessage()).contains(bad.toString()).doesNotContain("boom");
        assertThat(statusOf(bad)).isEqualTo("PUBLISHED");
        assertThat(statusOf(good)).isEqualTo("CLOSED");
        job.run(at(close.plusSeconds(2))); // picked up on the next run
        assertThat(statusOf(bad)).isEqualTo("CLOSED");
    }

    @Test
    void jobSkipsWhenLockHeld() throws Exception {
        Instant close = uniqueClose();
        UUID id = published(close);
        try (Connection other = dataSource.getConnection()) {
            other.createStatement().execute("select pg_advisory_lock(" + RfiDeadlineJob.LOCK_KEY + ")");
            try {
                job.run(at(close.plusSeconds(1)));
                assertThat(statusOf(id)).isEqualTo("PUBLISHED");
            } finally {
                other.createStatement().execute("select pg_advisory_unlock(" + RfiDeadlineJob.LOCK_KEY + ")");
            }
        }
        job.run(at(close.plusSeconds(1)));
        assertThat(statusOf(id)).isEqualTo("CLOSED");
    }

    // ---- job: reminders

    @Test
    void jobRunTwice_sendsEachReminderOnce() throws Exception {
        Instant close = uniqueClose();
        UUID id = published(close);
        TestVendor v = qualified();
        mail.reset();

        job.run(at(close.minus(Duration.ofDays(4)))); // outside the window
        assertThat(mail.sentTo(email(v))).isEmpty();

        job.run(at(close.minus(Duration.ofDays(2))));
        job.run(at(close.minus(Duration.ofDays(2)).plusSeconds(60)));
        assertThat(remindersFor(id, v.vendorId(), "3D")).isEqualTo(1);
        assertThat(mail.sentTo(email(v))).hasSize(1);
        SimpleMailMessage m3 = mail.sentTo(email(v)).get(0);
        assertThat(m3.getSubject()).startsWith("[RFI Portal] Reminder: RFI-").contains("closes in 3 days");
        assertThat(m3.getText()).contains("/vendor/rfis/" + id).contains(close.toString()).contains("UTC");

        job.run(at(close.minus(Duration.ofHours(12))));
        job.run(at(close.minus(Duration.ofHours(11))));
        assertThat(remindersFor(id, v.vendorId(), "1D")).isEqualTo(1);
        assertThat(mail.sentTo(email(v))).hasSize(2);
        assertThat(mail.sentTo(email(v)).get(1).getSubject()).contains("closes in 1 day").doesNotContain("days");
        assertThat(jdbc.queryForObject("select count(*) from reminder_log where rfi_id = ? and vendor_id = ?",
                Integer.class, id, v.vendorId())).isEqualTo(2);
    }

    @Test
    void rfiAlreadyWithinOneDay_getsOnly1D() throws Exception {
        Instant close = uniqueClose();
        UUID id = published(close);
        TestVendor v = qualified();
        job.run(at(close.minus(Duration.ofHours(5))));
        assertThat(remindersFor(id, v.vendorId(), "1D")).isEqualTo(1);
        assertThat(remindersFor(id, v.vendorId(), "3D")).isZero();
    }

    @Test
    void reminderSkipsVendorsWhoAlreadySubmitted_andNonQualified() throws Exception {
        Instant close = uniqueClose();
        UUID id = published(close);
        TestVendor done = qualified();
        TestVendor waiting = qualified();
        TestVendor draftOnly = qualified();
        TestVendor withdrawn = qualified();
        TestVendor registered = newVendor("sub-dl-r-" + UUID.randomUUID(), "REGISTERED");
        TestVendor rejected = newVendor("sub-dl-x-" + UUID.randomUUID(), "REJECTED");
        jdbc.update("insert into rfi_responses (id, rfi_id, vendor_id, status, submitted_at, draft_json, submitted_json) "
                + "values (?,?,?,'SUBMITTED', now(), '{}', '{}')", UUID.randomUUID(), id, done.vendorId());
        jdbc.update("insert into rfi_responses (id, rfi_id, vendor_id, status, submitted_at, draft_json, submitted_json) "
                + "values (?,?,?,'WITHDRAWN', now(), '{}', '{}')", UUID.randomUUID(), id, withdrawn.vendorId());
        jdbc.update("insert into rfi_responses (id, rfi_id, vendor_id, status) values (?,?,?,'DRAFT')",
                UUID.randomUUID(), id, draftOnly.vendorId());
        mail.reset();

        job.run(at(close.minus(Duration.ofDays(2))));
        assertThat(remindersFor(id, done.vendorId(), "3D")).isZero();
        assertThat(remindersFor(id, registered.vendorId(), "3D")).isZero();
        assertThat(remindersFor(id, rejected.vendorId(), "3D")).isZero();
        assertThat(remindersFor(id, waiting.vendorId(), "3D")).isEqualTo(1);
        assertThat(remindersFor(id, draftOnly.vendorId(), "3D")).isEqualTo(1);
        assertThat(remindersFor(id, withdrawn.vendorId(), "3D")).as("a withdrawn response is not a response").isEqualTo(1);
        assertThat(mail.recipients()).contains(email(waiting), email(draftOnly))
                .doesNotContain(email(done), email(registered), email(rejected));
    }

    // ---- batching and retryable dispatch loss

    private void insertQualifiedVendors(String prefix, int n) {
        for (int i = 0; i < n; i++) {
            UUID user = UUID.randomUUID();
            jdbc.update("insert into users (id, keycloak_sub, email) values (?,?,?)", user, prefix + i, prefix + i + "@bulk.example");
            jdbc.update("insert into vendors (id, user_id, company_name, contact_email, status) values (?,?,?,?,'QUALIFIED')",
                    UUID.randomUUID(), user, "Bulk " + i, prefix + i + "@bulk.example");
        }
    }

    @Test
    void manyVendors_oneEvent_oneMailEach_andRerunSendsNothingMore() throws Exception {
        Instant close = uniqueClose();
        UUID id = published(close);
        String prefix = "bulk-" + UUID.randomUUID() + "-";
        insertQualifiedVendors(prefix, 250);
        mail.reset();

        job.run(at(close.minus(Duration.ofDays(2))));
        job.run(at(close.minus(Duration.ofDays(2)).plusSeconds(60)));

        assertThat(events.stream(DeadlineReminders.class).filter(e -> e.rfiId().equals(id))).hasSize(1);
        for (int i = 0; i < 250; i++) {
            assertThat(mail.sentTo(prefix + i + "@bulk.example")).as("mail %d", i).hasSize(1);
        }
    }

    @Test
    void rejectedDispatch_removesLogRows_andNextRunResends() throws Exception {
        Instant close = uniqueClose();
        UUID id = published(close);
        TestVendor v = qualified();
        mail.reset();

        Object original = org.springframework.test.util.ReflectionTestUtils.getField(notifications, "executor");
        org.springframework.test.util.ReflectionTestUtils.setField(notifications, "executor",
                (java.util.concurrent.Executor) r -> { throw new java.util.concurrent.RejectedExecutionException("full"); });
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(com.rfiportal.notify.NotificationService.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logs =
                new ch.qos.logback.core.read.ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        logger.setAdditive(false);
        try {
            job.run(at(close.minus(Duration.ofDays(2))));
        } finally {
            logger.detachAppender(logs);
            logger.setAdditive(true);
            org.springframework.test.util.ReflectionTestUtils.setField(notifications, "executor", original);
        }
        // (earlier tests' RFIs also get auto-closed at this simulated time; only this RFI's reminders are asserted)
        assertThat(logs.list).filteredOn(l -> l.getFormattedMessage().contains("DeadlineReminders"))
                .singleElement().satisfies(l -> assertThat(l.getFormattedMessage()).contains(id.toString()));
        assertThat(logRows(id)).isZero();
        assertThat(mail.sentTo(email(v))).isEmpty();

        job.run(at(close.minus(Duration.ofDays(2)).plusSeconds(60)));
        job.run(at(close.minus(Duration.ofDays(2)).plusSeconds(120)));
        assertThat(mail.sentTo(email(v))).hasSize(1);
        assertThat(logRows(id)).isPositive();
    }
}
