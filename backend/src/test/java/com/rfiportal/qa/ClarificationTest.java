package com.rfiportal.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.rfiportal.notify.NotificationService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.notify.DomainEvents.ClarificationAnswered;
import com.rfiportal.notify.DomainEvents.ClarificationAsked;
import com.rfiportal.notify.RecordingMailSender;
import com.rfiportal.rfi.WorkflowTestSupport;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@RecordApplicationEvents
class ClarificationTest extends WorkflowTestSupport {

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

        @Bean
        FailingAskListener failingAskListener() { return new FailingAskListener(); }
    }

    /** Fails the ask transaction just before commit while armed (to prove a failed ask does not burn a rate slot). */
    static class FailingAskListener {
        volatile boolean armed;

        @org.springframework.transaction.event.TransactionalEventListener(
                phase = org.springframework.transaction.event.TransactionPhase.BEFORE_COMMIT)
        void on(ClarificationAsked e) {
            if (armed) {
                throw new IllegalStateException("forced failure");
            }
        }
    }

    @Autowired TestClock clock;
    @Autowired FailingAskListener failing;
    @Autowired ClarificationService service;
    @Autowired RecordingMailSender mail;
    @Autowired ApplicationEvents events;

    @BeforeEach
    void reset() { mail.reset(); clock.fixed = null; failing.armed = false; }

    @AfterEach
    void unpin() { clock.fixed = null; failing.armed = false; }

    // ---- helpers

    private TestVendor qualified() { return newVendor("sub-cl-" + UUID.randomUUID(), "QUALIFIED"); }

    private ResultActions ask(UUID rfi, RequestPostProcessor who, String q) throws Exception {
        return mvc.perform(post("/api/vendor/rfis/" + rfi + "/clarifications").with(who)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("question", q))));
    }

    private ResultActions answer(UUID id, RequestPostProcessor who, String pub, String ans) throws Exception {
        return mvc.perform(post("/api/clarifications/" + id + "/answer").with(who)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("publicQuestionText", pub, "answerText", ans))));
    }

    private ResultActions unpublish(UUID id, RequestPostProcessor who, String reason) throws Exception {
        return mvc.perform(post("/api/clarifications/" + id + "/unpublish").with(who)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("reason", reason))));
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private JsonNode vendorView(UUID rfi, TestVendor v) throws Exception {
        return body(mvc.perform(get("/api/vendor/rfis/" + rfi + "/clarifications").with(v.caller()))
                .andExpect(status().isOk()));
    }

    private JsonNode staffView(UUID rfi, RequestPostProcessor who) throws Exception {
        return body(mvc.perform(get("/api/rfis/" + rfi + "/clarifications").with(who)).andExpect(status().isOk()));
    }

    /** Asks as the vendor and returns the new clarification id (read from the staff list by question text). */
    private UUID asked(UUID rfi, TestVendor v, String q) throws Exception {
        ask(rfi, v.caller(), q).andExpect(status().isCreated());
        return UUID.fromString(jdbc.queryForObject(
                "select id::text from clarifications where rfi_id = ? and asked_by_vendor_id = ? and question_text = ?",
                String.class, rfi, v.vendorId(), q));
    }

    private static Set<String> fields(JsonNode n) {
        Set<String> s = new TreeSet<>();
        n.fieldNames().forEachRemaining(s::add);
        return s;
    }

    private List<SimpleMailMessage> mailWithSubject(String part) {
        return mail.sent().stream().filter(m -> m.getSubject().contains(part)).toList();
    }

    private int audit(String action, UUID entity) {
        return jdbc.queryForObject("select count(*) from audit_log where action = ? and entity_id = ?",
                Integer.class, action, entity.toString());
    }

    // ---- asking

    @Test
    void vendorQuestionAfterClose_409() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        asked(rfi, v, "before");
        // closed: the vendor has a response so the RFI is visible to them, but questions are no longer accepted
        jdbc.update("insert into rfi_responses (id, rfi_id, vendor_id, status) values (?,?,?, 'DRAFT')",
                UUID.randomUUID(), rfi, v.vendorId());
        act(rfi, "close", sme()).andExpect(status().isOk());
        ask(rfi, v.caller(), "after").andExpect(status().isConflict());

        // past the deadline while still PUBLISHED is also refused, and exactly at the deadline too
        UUID open = publishedRfi();
        Instant closeAt = jdbc.queryForObject("select close_at from rfis where id = ?", java.sql.Timestamp.class, open)
                .toInstant();
        clock.fixed = closeAt;
        ask(open, v.caller(), "late").andExpect(status().isConflict());
        clock.fixed = closeAt.minusSeconds(1);
        ask(open, v.caller(), "in time").andExpect(status().isCreated());
    }

    @Test
    void unqualifiedVendorCannotAsk_404() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor pending = newVendor("sub-cl-p-" + UUID.randomUUID(), "DOCS_SUBMITTED");
        ask(rfi, pending.caller(), "hello").andExpect(status().isNotFound());
        mvc.perform(get("/api/vendor/rfis/" + rfi + "/clarifications").with(pending.caller()))
                .andExpect(status().isNotFound());
        ask(UUID.randomUUID(), qualified().caller(), "hello").andExpect(status().isNotFound());
        UUID draft = newRfiWithSurvey();
        ask(draft, qualified().caller(), "hello").andExpect(status().isNotFound());
    }

    @Test
    void askValidation_blankAndTooLong_400_plainTextStored() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        ask(rfi, v.caller(), "   ").andExpect(status().isBadRequest());
        ask(rfi, v.caller(), "x".repeat(2001)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/vendor/rfis/" + rfi + "/clarifications").with(v.caller())
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        ask(rfi, v.caller(), "x".repeat(2000)).andExpect(status().isCreated());
        JsonNode created = body(ask(rfi, v.caller(), "<b>markup</b>").andExpect(status().isCreated()));
        assertThat(created.get("questionText").asText()).isEqualTo("<b>markup</b>");
        assertThat(fields(created)).containsExactly("askedAt", "questionText", "status");
        assertThat(created.get("status").asText()).isEqualTo("PENDING");
    }

    @Test
    void perVendorLimit20_409_andRateGuard429() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        clock.fixed = Instant.now();
        Instant base = clock.fixed;
        for (int i = 0; i < 20; i++) {
            clock.fixed = base.plusSeconds(61L * (i / 5)).plusSeconds(i % 5);
            ask(rfi, v.caller(), "q" + i).andExpect(status().isCreated());
        }
        clock.fixed = base.plusSeconds(61L * 10);
        ask(rfi, v.caller(), "q21").andExpect(status().isConflict());

        TestVendor w = qualified();
        clock.fixed = base;
        for (int i = 0; i < 5; i++) {
            ask(rfi, w.caller(), "w" + i).andExpect(status().isCreated());
        }
        ask(rfi, w.caller(), "w5").andExpect(status().isTooManyRequests());
        // another vendor is unaffected and the window slides
        ask(rfi, qualified().caller(), "other").andExpect(status().isCreated());
        clock.fixed = base.plusSeconds(61);
        ask(rfi, w.caller(), "w6").andExpect(status().isCreated());
    }

    @Test
    void askedEvent_emailsOnlyTheSme_withTruncatedQuestion() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        String longQ = "Q".repeat(1500);
        ask(rfi, v.caller(), longQ).andExpect(status().isCreated());
        assertThat(events.stream(ClarificationAsked.class).count()).isEqualTo(1);
        List<SimpleMailMessage> sent = mailWithSubject("New clarification question for RFI-");
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).getTo()).containsExactly("sub-wf-sme@example.com");
        assertThat(sent.get(0).getText()).contains("/rfis/" + rfi).contains("Q".repeat(1000))
                .doesNotContain("Q".repeat(1001));
    }

    // ---- answering

    @Test
    void smeNotOwner_cannotAnswer_403() throws Exception {
        UUID rfi = publishedRfi();
        UUID c = asked(rfi, qualified(), "Why?");
        answer(c, otherSme(), "Why?", "Because").andExpect(status().isForbidden());
        answer(c, admin(), "Why?", "Because").andExpect(status().isForbidden());
        answer(c, qualified().caller(), "Why?", "Because").andExpect(status().isForbidden());
        answer(UUID.randomUUID(), sme(), "Why?", "Because").andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select status from clarifications where id = ?", String.class, c))
                .isEqualTo("OPEN");
    }

    @Test
    void legalCannotAnswer_403_smeCannotUnpublish_403() throws Exception {
        UUID rfi = publishedRfi();
        UUID c = asked(rfi, qualified(), "Why?");
        answer(c, legal(), "Why?", "Because").andExpect(status().isForbidden());
        answer(c, sme(), "Why?", "Because").andExpect(status().isOk());
        unpublish(c, sme(), "no").andExpect(status().isForbidden());
        unpublish(c, otherSme(), "no").andExpect(status().isForbidden());
        unpublish(c, admin(), "no").andExpect(status().isForbidden());
    }

    @Test
    void answerValidation_400() throws Exception {
        UUID rfi = publishedRfi();
        UUID c = asked(rfi, qualified(), "Why?");
        answer(c, sme(), " ", "A").andExpect(status().isBadRequest());
        answer(c, sme(), "P", " ").andExpect(status().isBadRequest());
        answer(c, sme(), "P".repeat(2001), "A").andExpect(status().isBadRequest());
        answer(c, sme(), "P", "A".repeat(10001)).andExpect(status().isBadRequest());
        answer(c, sme(), "P".repeat(2000), "A".repeat(10000)).andExpect(status().isOk());
        unpublish(c, legal(), " ").andExpect(status().isBadRequest());
        unpublish(c, legal(), "r".repeat(1001)).andExpect(status().isBadRequest());
    }

    @Test
    void answerPublishesSanitisedQuestion_andEmailsVendors() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor asker = qualified();
        TestVendor other = qualified();
        TestVendor pending = newVendor("sub-cl-pend-" + UUID.randomUUID(), "DOCS_SUBMITTED");
        UUID c = asked(rfi, asker, "Acme Corp here: can we use subcontractors?");
        mail.reset();

        answer(c, sme(), "Can vendors use subcontractors?", "Yes, with notice.").andExpect(status().isOk());

        List<SimpleMailMessage> sent = mailWithSubject("Clarification published for RFI-");
        List<String> to = sent.stream().flatMap(m -> java.util.Arrays.stream(m.getTo())).toList();
        assertThat(to).contains(email(asker), email(other))
                .doesNotContain(email(pending));
        assertThat(to).doesNotHaveDuplicates();
        for (SimpleMailMessage m : sent) {
            assertThat(m.getText()).contains("Can vendors use subcontractors?").contains("Yes, with notice.")
                    .contains("/vendor/rfis/" + rfi).doesNotContain("Acme");
            assertThat(m.getSubject()).isEqualTo(sent.get(0).getSubject());
            assertThat(m.getText()).isEqualTo(sent.get(0).getText());
        }
        assertThat(events.stream(ClarificationAnswered.class).filter(ClarificationAnswered::firstPublication).count())
                .isEqualTo(1);
        assertThat(audit("CLARIFICATION_ANSWERED", c)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select detail->>'kind' from audit_log where action = 'CLARIFICATION_ANSWERED' "
                + "and entity_id = ?", String.class, c.toString())).isEqualTo("first");
    }

    @Test
    void editOfPublishedAnswer_sendsNoVendorEmail() throws Exception {
        UUID rfi = publishedRfi();
        UUID c = asked(rfi, qualified(), "Q?");
        answer(c, sme(), "Pub?", "v1").andExpect(status().isOk());
        Instant firstAt = answeredAt(c);
        mail.reset();
        clock.fixed = Instant.now().plusSeconds(120);
        answer(c, sme(), "Pub?", "v2 edited").andExpect(status().isOk());
        assertThat(answeredAt(c)).isEqualTo(firstAt);
        assertThat(jdbc.queryForObject("select last_edited_at from clarifications where id = ?",
                java.sql.Timestamp.class, c).toInstant()).isEqualTo(clock.fixed.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        assertThat(mailWithSubject("Clarification published")).isEmpty();
        assertThat(mail.sent()).isEmpty();
        assertThat(jdbc.queryForObject("select answer_text from clarifications where id = ?", String.class, c))
                .isEqualTo("v2 edited");
        List<String> kinds = jdbc.queryForList("select detail->>'kind' from audit_log where action = "
                + "'CLARIFICATION_ANSWERED' and entity_id = ? order by seq", String.class, c.toString());
        assertThat(kinds).containsExactly("first", "edited");
    }

    // ---- unpublish

    @Test
    void unpublishHidesFromVendors_andOwnQuestionShowsStaffWithdrawn() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor asker = qualified();
        TestVendor other = qualified();
        UUID c = asked(rfi, asker, "Secret original");
        unpublish(c, legal(), "too early").andExpect(status().isConflict());
        answer(c, sme(), "Public version", "The answer").andExpect(status().isOk());

        assertThat(vendorView(rfi, other).get("published")).hasSize(1);
        assertThat(vendorView(rfi, asker).get("mine").get(0).get("status").asText()).isEqualTo("ANSWERED");

        unpublish(c, legal(), "contains an error").andExpect(status().isOk());
        assertThat(vendorView(rfi, other).get("published")).isEmpty();
        assertThat(vendorView(rfi, other).get("mine")).isEmpty();
        JsonNode mine = vendorView(rfi, asker);
        assertThat(mine.get("published")).isEmpty();
        assertThat(mine.get("mine").get(0).get("status").asText()).isEqualTo("WITHDRAWN_BY_STAFF");
        assertThat(mine.get("mine").get(0).get("questionText").asText()).isEqualTo("Secret original");
        unpublish(c, legal(), "again").andExpect(status().isConflict());

        assertThat(audit("CLARIFICATION_UNPUBLISHED", c)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select detail->>'reason' from audit_log where action = "
                + "'CLARIFICATION_UNPUBLISHED' and entity_id = ?", String.class, c.toString()))
                .isEqualTo("contains an error");

        // re-answer republishes and emails vendors again
        mail.reset();
        answer(c, sme(), "Public version 2", "Fixed").andExpect(status().isOk());
        assertThat(vendorView(rfi, other).get("published")).hasSize(1);
        assertThat(mailWithSubject("Clarification published for RFI-")).isNotEmpty();
    }

    @Test
    void answeringAndUnpublishingWorkWhenClosed_askingDoesNot() throws Exception {
        UUID rfi = publishedRfi();
        UUID c = asked(rfi, qualified(), "Q?");
        act(rfi, "close", sme()).andExpect(status().isOk());
        answer(c, sme(), "P", "A").andExpect(status().isOk());
        unpublish(c, legal(), "r").andExpect(status().isOk());
    }

    @Test
    void answerOnDraftRfiIsNotPossible_noClarificationsExist() throws Exception {
        UUID draft = newRfiWithSurvey();
        assertThat(staffView(draft, sme())).isEmpty();
        mvc.perform(get("/api/rfis/" + UUID.randomUUID() + "/clarifications").with(sme())).andExpect(status().isNotFound());
        mvc.perform(get("/api/rfis/" + draft + "/clarifications").with(qualified().caller()))
                .andExpect(status().isForbidden());
    }

    // ---- visibility

    @Test
    void vendorsNeverSeeAskerOrOriginalText() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor a = qualified();
        TestVendor b = qualified();
        UUID answered = asked(rfi, a, "ORIGINAL-A with identity");
        UUID pendingA = asked(rfi, a, "PENDING-A");
        UUID unpub = asked(rfi, a, "UNPUBLISHED-A");
        answer(answered, sme(), "Public A", "Answer A").andExpect(status().isOk());
        answer(unpub, sme(), "Public U", "Answer U").andExpect(status().isOk());
        unpublish(unpub, legal(), "wrong").andExpect(status().isOk());
        UUID bq = asked(rfi, b, "ORIGINAL-B");
        answer(bq, sme(), "Public B", "Answer B").andExpect(status().isOk());

        JsonNode forB = vendorView(rfi, b);
        assertThat(fields(forB)).containsExactly("mine", "published");
        assertThat(forB.get("published")).hasSize(2);
        for (JsonNode p : forB.get("published")) {
            assertThat(fields(p)).containsExactly("answerText", "answeredAt", "publicQuestionText");
        }
        assertThat(forB.get("mine")).hasSize(1);
        assertThat(fields(forB.get("mine").get(0))).containsExactly("askedAt", "questionText", "status");
        String raw = forB.toString();
        assertThat(raw).doesNotContain("ORIGINAL-A").doesNotContain("PENDING-A").doesNotContain("UNPUBLISHED-A")
                .doesNotContain("Public U").doesNotContain("Answer U").doesNotContain(a.vendorId().toString())
                .doesNotContain("Co sub-cl-").doesNotContain(answered.toString());

        JsonNode forA = vendorView(rfi, a);
        assertThat(forA.get("mine")).hasSize(3);
        List<String> statuses = new ArrayList<>();
        forA.get("mine").forEach(n -> statuses.add(n.get("questionText").asText() + "=" + n.get("status").asText()));
        assertThat(statuses).containsExactlyInAnyOrder("ORIGINAL-A with identity=ANSWERED", "PENDING-A=PENDING",
                "UNPUBLISHED-A=WITHDRAWN_BY_STAFF");
        assertThat(forA.toString()).doesNotContain("ORIGINAL-B").doesNotContain(pendingA.toString());
    }

    @Test
    void publishedListIsNewestFirst() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        UUID first = asked(rfi, v, "one");
        UUID second = asked(rfi, v, "two");
        answer(first, sme(), "First?", "a1").andExpect(status().isOk());
        Thread.sleep(5);
        answer(second, sme(), "Second?", "a2").andExpect(status().isOk());
        JsonNode pub = vendorView(rfi, v).get("published");
        assertThat(pub.get(0).get("publicQuestionText").asText()).isEqualTo("Second?");
        assertThat(pub.get(1).get("publicQuestionText").asText()).isEqualTo("First?");
    }

    @Test
    void staffSeeEverything_adminReadOnly() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        UUID c = asked(rfi, v, "Original text");
        answer(c, sme(), "Public text", "Answer").andExpect(status().isOk());
        for (RequestPostProcessor who : List.of(sme(), legal(), admin(), otherSme())) {
            JsonNode list = staffView(rfi, who);
            assertThat(list).hasSize(1);
            JsonNode n = list.get(0);
            assertThat(fields(n)).containsExactly("answerText", "answeredAt", "answeredBy", "askedAt",
                    "askedByVendorId", "askedByVendorLegalName", "id", "lastEditedAt", "publicQuestionText", "questionText", "rfiId", "status",
                    "unpublishedAt", "unpublishedBy");
            assertThat(n.get("questionText").asText()).isEqualTo("Original text");
            assertThat(n.get("askedByVendorLegalName").asText()).isEqualTo("Co " + email(v).replace("@example.com", ""));
            assertThat(n.get("status").asText()).isEqualTo("ANSWERED");
        }
    }

    @Test
    void auditRows_forAsked() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        UUID c = asked(rfi, v, "Audited");
        assertThat(audit("CLARIFICATION_ASKED", c)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select actor_id from audit_log where action = 'CLARIFICATION_ASKED' "
                + "and entity_id = ?", UUID.class, c.toString())).isEqualTo(v.userId());
    }

    private Instant answeredAt(UUID c) {
        return jdbc.queryForObject("select answered_at from clarifications where id = ?", java.sql.Timestamp.class, c)
                .toInstant();
    }

    private String email(TestVendor v) {
        return jdbc.queryForObject("select email from users where id = ?", String.class, v.userId());
    }

    // ---- guard hardening

    @Test
    void failedAskDoesNotConsumeRateGuard() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        clock.fixed = Instant.now();
        failing.armed = true;
        for (int i = 0; i < 6; i++) {
            try {
                ask(rfi, v.caller(), "doomed " + i);
            } catch (Exception expected) {
                // the forced failure surfaces as a server error; the transaction rolled back
            }
        }
        failing.armed = false;
        assertThat(jdbc.queryForObject("select count(*) from clarifications where asked_by_vendor_id = ?",
                Integer.class, v.vendorId())).isZero();
        assertThat(service.isTracked(v.vendorId())).isFalse();
        for (int i = 0; i < 5; i++) {
            ask(rfi, v.caller(), "ok " + i).andExpect(status().isCreated());
        }
        ask(rfi, v.caller(), "one too many").andExpect(status().isTooManyRequests());
    }

    @Test
    void rateGuardEvictsIdleVendors() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor idle = qualified();
        TestVendor busy = qualified();
        Instant t = Instant.now();
        clock.fixed = t;
        ask(rfi, idle.caller(), "once").andExpect(status().isCreated());
        assertThat(service.isTracked(idle.vendorId())).isTrue();
        clock.fixed = t.plusSeconds(61);
        ask(rfi, busy.caller(), "sweeps the idle entry").andExpect(status().isCreated());
        assertThat(service.isTracked(idle.vendorId())).isFalse();
        assertThat(service.isTracked(busy.vendorId())).isTrue();
        // a vendor's own entry also disappears once its window has emptied and it asks again later is re-created
        clock.fixed = t.plusSeconds(200);
        ask(rfi, idle.caller(), "again").andExpect(status().isCreated());
        assertThat(service.isTracked(idle.vendorId())).isTrue();
    }

    @Test
    void concurrentAsksAtNineteen_exactlyOneMoreSucceeds() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        for (int i = 0; i < 19; i++) {
            jdbc.update("insert into clarifications (id, rfi_id, asked_by_vendor_id, question_text, status, asked_at) "
                    + "values (?,?,?,?, 'OPEN', now())", UUID.randomUUID(), rfi, v.vendorId(), "seed " + i);
        }
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int n = i;
            results.add(pool.submit(() -> {
                go.await();
                return ask(rfi, v.caller(), "race " + n).andReturn().getResponse().getStatus();
            }));
        }
        go.countDown();
        List<Integer> codes = new ArrayList<>();
        for (Future<Integer> f : results) {
            codes.add(f.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();
        assertThat(codes.stream().filter(c -> c == 201).count()).isEqualTo(1);
        assertThat(codes.stream().filter(c -> c == 409).count()).isEqualTo(threads - 1);
        assertThat(jdbc.queryForObject("select count(*) from clarifications where asked_by_vendor_id = ?",
                Integer.class, v.vendorId())).isEqualTo(20);
    }

    // ---- notification failure isolation

    private ListAppender<ILoggingEvent> captureNotificationLog() {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(NotificationService.class);
        logger.addAppender(appender);
        logger.setAdditive(false); // the expected failures are asserted here, not printed
        return appender;
    }

    private void releaseLog(ListAppender<ILoggingEvent> appender) {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(NotificationService.class);
        logger.detachAppender(appender);
        logger.setAdditive(true);
    }

    @Test
    void smtpDown_askAndAnswerStillCommit_logsCarryNoAddresses() throws Exception {
        ListAppender<ILoggingEvent> log = captureNotificationLog();
        try {
            UUID rfi = publishedRfi();
            TestVendor v = qualified();
            mail.setDown(true);
            UUID c = asked(rfi, v, "Will mail fail?");
            answer(c, sme(), "Public", "Answer").andExpect(status().isOk());
            assertThat(jdbc.queryForObject("select status from clarifications where id = ?", String.class, c))
                    .isEqualTo("ANSWERED");
            assertThat(log.list).isNotEmpty();
            for (ILoggingEvent e : log.list) {
                assertThat(e.getFormattedMessage()).doesNotContain("@");
                assertThat(e.getThrowableProxy()).isNull();
            }
        } finally {
            releaseLog(log);
        }
    }

    @Test
    void oneFailingRecipient_doesNotStopTheOthers() throws Exception {
        ListAppender<ILoggingEvent> log = captureNotificationLog();
        try {
            UUID rfi = publishedRfi();
            TestVendor bad = qualified();
            TestVendor good = qualified();
            UUID c = asked(rfi, good, "Q for isolation");
            mail.reset();
            mail.failFor(email(bad));
            answer(c, sme(), "Public", "Answer").andExpect(status().isOk());
            assertThat(mail.sentTo(email(bad))).isEmpty();
            assertThat(mail.sentTo(email(good))).hasSize(1);
            assertThat(log.list).allSatisfy(e -> assertThat(e.getFormattedMessage()).doesNotContain("@"));
        } finally {
            releaseLog(log);
        }
    }
}
