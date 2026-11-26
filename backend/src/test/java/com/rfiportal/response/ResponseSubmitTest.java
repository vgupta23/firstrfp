package com.rfiportal.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.notify.RecordingMailSender;
import com.rfiportal.rfi.WorkflowTestSupport;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class ResponseSubmitTest extends WorkflowTestSupport {

    /** The system clock until a test pins it, so the exact deadline can be tested. */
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

    @Autowired TestClock clock;
    @Autowired RecordingMailSender mail;

    private static final String ANSWERS = "{\"q1\":\"hello\"}";

    @BeforeEach
    void reset() { mail.reset(); clock.fixed = null; }

    @AfterEach
    void unpin() { clock.fixed = null; }

    private TestVendor qualified() { return newVendor("sub-sub-" + UUID.randomUUID(), "QUALIFIED"); }

    private ResultActions save(UUID rfi, RequestPostProcessor who, String answers) throws Exception {
        return mvc.perform(put("/api/vendor/rfis/" + rfi + "/response").with(who)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("answersJson", answers))));
    }

    private ResultActions submit(UUID rfi, RequestPostProcessor who) throws Exception {
        return mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/submit").with(who));
    }

    private ResultActions withdraw(UUID rfi, RequestPostProcessor who) throws Exception {
        return mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/withdraw").with(who));
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private JsonNode staffList(UUID rfi) throws Exception {
        return body(mvc.perform(get("/api/rfis/" + rfi + "/responses").with(sme())).andExpect(status().isOk()));
    }

    private JsonNode own(UUID rfi, TestVendor v) throws Exception {
        return body(mvc.perform(get("/api/vendor/rfis/" + rfi + "/response").with(v.caller())).andExpect(status().isOk()));
    }

    private UUID publishedWith(String survey) throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), survey).andExpect(status().isOk());
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "approve", legal()).andExpect(status().isOk());
        act(id, "publish", sme()).andExpect(status().isOk());
        return id;
    }

    private String email(TestVendor v) {
        return jdbc.queryForObject("select email from users where id = ?", String.class, v.userId());
    }

    private int auditCount(String action, UUID rfi) {
        return jdbc.queryForObject("select count(*) from audit_log where action = ? and detail->>'rfiId' = ?",
                Integer.class, action, rfi.toString());
    }

    // ---- draft / submit / revise / withdraw

    @Test
    void saveDraft_isInvisibleToSme() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        mail.reset();
        save(rfi, v.caller(), "{\"q1\":\"DRAFT-SECRET\"}").andExpect(status().isOk());
        assertThat(staffList(rfi)).isEmpty();
        assertThat(own(rfi, v).get("status").asText()).isEqualTo("DRAFT");
        assertThat(mail.sent()).isEmpty();
        assertThat(auditCount("RESPONSE_SUBMITTED", rfi)).isZero();
    }

    @Test
    void submit_makesVisible_andSendsConfirmationWithTimestamp() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        save(rfi, v.caller(), ANSWERS).andExpect(status().isOk());
        mail.reset();
        JsonNode r = body(submit(rfi, v.caller()).andExpect(status().isOk()));
        assertThat(r.get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(r.get("hasUnsubmittedChanges").asBoolean()).isFalse();
        String at = r.get("submittedAt").asText();

        JsonNode list = staffList(rfi);
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("submittedJson").asText()).contains("hello");
        assertThat(list.get(0).has("draftJson")).isFalse();
        assertThat(list.get(0).get("vendorName").asText()).startsWith("Co sub-sub-");

        var confirmation = mail.sentTo(email(v));
        assertThat(confirmation).hasSize(1);
        String number = jdbc.queryForObject("select rfi_number from rfis where id = ?", String.class, rfi);
        assertThat(confirmation.get(0).getSubject()).isEqualTo("[RFI Portal] Response received for " + number);
        // the email carries the stored submission instant in UTC ISO
        Instant stored = jdbc.queryForObject("select submitted_at from rfi_responses where rfi_id = ?",
                java.sql.Timestamp.class, rfi).toInstant();
        assertThat(Instant.parse(at)).isEqualTo(stored);
        assertThat(confirmation.get(0).getText()).contains(number).contains(stored.toString())
                .contains("/vendor/responses/" + rfi);
        assertThat(mail.sentTo("sub-wf-sme@example.com")).hasSize(1);
        assertThat(auditCount("RESPONSE_SUBMITTED", rfi)).isEqualTo(1);
    }

    @Test
    void submitWithBody_savesItAsTheDraftFirst_andNoDraftAtAllIs400() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        submit(rfi, v.caller()).andExpect(status().isBadRequest());
        mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/submit").with(v.caller())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("answersJson", "{\"q1\":\"inline\"}"))))
                .andExpect(status().isOk());
        assertThat(staffList(rfi).get(0).get("submittedJson").asText()).contains("inline");
        mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/submit").with(v.caller())
                .contentType(MediaType.APPLICATION_JSON).content("{\"answersJson\":\"nope\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void editAfterSubmit_smeStillSeesLastSubmittedUntilResubmit() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        save(rfi, v.caller(), "{\"q1\":\"v1\"}").andExpect(status().isOk());
        submit(rfi, v.caller()).andExpect(status().isOk());
        JsonNode edited = body(save(rfi, v.caller(), "{\"q1\":\"v2-draft\"}").andExpect(status().isOk()));
        assertThat(edited.get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(edited.get("hasUnsubmittedChanges").asBoolean()).isTrue();
        JsonNode mine = own(rfi, v);
        assertThat(mine.get("hasUnsubmittedChanges").asBoolean()).isTrue();
        assertThat(mine.get("draftJson").asText()).contains("v2-draft");

        JsonNode seen = staffList(rfi);
        assertThat(seen.get(0).get("submittedJson").asText()).contains("v1").doesNotContain("v2-draft");
        // the vendor's history shows the submitted version
        JsonNode detail = body(mvc.perform(get("/api/vendor/responses/" + rfi).with(v.caller()))
                .andExpect(status().isOk()));
        assertThat(detail.get("answersJson").asText()).contains("v1");
        assertThat(detail.get("status").asText()).isEqualTo("SUBMITTED");

        Instant first = Instant.parse(seen.get(0).get("submittedAt").asText());
        mail.reset();
        submit(rfi, v.caller()).andExpect(status().isOk());
        JsonNode after = staffList(rfi);
        assertThat(after.get(0).get("submittedJson").asText()).contains("v2-draft");
        assertThat(Instant.parse(after.get(0).get("submittedAt").asText())).isAfterOrEqualTo(first);
        assertThat(own(rfi, v).get("hasUnsubmittedChanges").asBoolean()).isFalse();
        // re-submit confirms again but does not notify the SME a second time
        assertThat(mail.recipients()).containsExactly(email(v));
    }

    @Test
    void sameDraftKeysInAnotherOrder_isNotAChange() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        save(rfi, v.caller(), "{\"a\":1,\"b\":2}").andExpect(status().isOk());
        submit(rfi, v.caller()).andExpect(status().isOk());
        save(rfi, v.caller(), "{\"b\":2,\"a\":1}").andExpect(status().isOk());
        assertThat(own(rfi, v).get("hasUnsubmittedChanges").asBoolean()).isFalse();
    }

    @Test
    void withdraw_hidesFromSme_andAllowsResubmitWhileOpen() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        withdraw(rfi, v.caller()).andExpect(status().isNotFound()); // no response yet
        save(rfi, v.caller(), ANSWERS).andExpect(status().isOk());
        withdraw(rfi, v.caller()).andExpect(status().isConflict()); // a draft is not submitted
        submit(rfi, v.caller()).andExpect(status().isOk());
        mail.reset();

        assertThat(body(withdraw(rfi, v.caller()).andExpect(status().isOk())).get("status").asText())
                .isEqualTo("WITHDRAWN");
        assertThat(staffList(rfi)).isEmpty();
        assertThat(mail.sent()).as("withdraw sends no email").isEmpty();
        assertThat(auditCount("RESPONSE_WITHDRAWN", rfi)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select submitted_json is not null from rfi_responses where rfi_id = ?",
                Boolean.class, rfi)).as("submitted version kept for audit").isTrue();
        withdraw(rfi, v.caller()).andExpect(status().isConflict());

        // saving a withdrawn response reopens it as a draft, still hidden
        assertThat(body(save(rfi, v.caller(), "{\"q1\":\"again\"}").andExpect(status().isOk())).get("status").asText())
                .isEqualTo("DRAFT");
        assertThat(staffList(rfi)).isEmpty();
        submit(rfi, v.caller()).andExpect(status().isOk());
        assertThat(staffList(rfi).get(0).get("submittedJson").asText()).contains("again");
        // already notified the SME before: no second notice
        assertThat(mail.sentTo("sub-wf-sme@example.com")).isEmpty();
    }

    @Test
    void withdrawnThenResubmitWithoutChanges_works() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        save(rfi, v.caller(), ANSWERS).andExpect(status().isOk());
        submit(rfi, v.caller()).andExpect(status().isOk());
        withdraw(rfi, v.caller()).andExpect(status().isOk());
        submit(rfi, v.caller()).andExpect(status().isOk());
        assertThat(staffList(rfi)).hasSize(1);
    }

    // ---- required answers

    private static final String REQUIRED_SURVEY = "{\"pages\":[{\"name\":\"p\",\"elements\":["
            + "{\"type\":\"text\",\"name\":\"name\",\"title\":\"Company contact\",\"isRequired\":true},"
            + "{\"type\":\"comment\",\"name\":\"notes\",\"title\":\"Notes\"},"
            + "{\"type\":\"text\",\"name\":\"cond\",\"title\":\"Conditional\",\"isRequired\":true,\"visibleIf\":\"{notes} = 'x'\"},"
            + "{\"type\":\"text\",\"name\":\"cond2\",\"title\":\"Conditional2\",\"isRequired\":true,\"requiredIf\":\"{notes} = 'x'\"},"
            + "{\"type\":\"panel\",\"name\":\"pnl\",\"elements\":[{\"type\":\"text\",\"name\":\"inner\",\"title\":\"Inner one\",\"isRequired\":true}]},"
            + "{\"type\":\"panel\",\"name\":\"pnl2\",\"enableIf\":\"{notes} = 'x'\",\"elements\":[{\"type\":\"text\",\"name\":\"hiddenInner\",\"isRequired\":true}]},"
            + "{\"type\":\"paneldynamic\",\"name\":\"rows\",\"title\":\"Rows\",\"templateElements\":["
            + "{\"type\":\"text\",\"name\":\"cell\",\"title\":\"Cell\",\"isRequired\":true}]}"
            + "]}],\"elements\":[{\"type\":\"boolean\",\"name\":\"flag\",\"title\":\"Flag\",\"isRequired\":true}]}";

    @Test
    void submitWithMissingRequiredAnswers_400_listsThemAndSavesTheDraftAnyway() throws Exception {
        UUID rfi = publishedWith(REQUIRED_SURVEY);
        TestVendor v = qualified();
        mail.reset();
        save(rfi, v.caller(), "{\"name\":\"  \",\"rows\":[{\"cell\":\"ok\"},{}]}").andExpect(status().isOk());
        String msg = body(submit(rfi, v.caller()).andExpect(status().isBadRequest())).get("message").asText();
        assertThat(msg).contains("Company contact", "Inner one", "Flag", "Cell")
                .doesNotContain("Conditional", "hiddenInner", "Notes");
        assertThat(staffList(rfi)).isEmpty();
        assertThat(mail.sent()).isEmpty();

        // false is an answer for a boolean; conditional questions never block
        save(rfi, v.caller(), "{\"name\":\"Ann\",\"inner\":\"x\",\"flag\":false,\"rows\":[{\"cell\":\"ok\"}]}")
                .andExpect(status().isOk());
        submit(rfi, v.caller()).andExpect(status().isOk());
        assertThat(staffList(rfi)).hasSize(1);
    }

    // ---- deadline

    @Test
    void anyChangeAfterClose_409() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        save(rfi, v.caller(), ANSWERS).andExpect(status().isOk());
        submit(rfi, v.caller()).andExpect(status().isOk());
        act(rfi, "close", sme()).andExpect(status().isOk());
        save(rfi, v.caller(), "{\"q1\":\"late\"}").andExpect(status().isConflict());
        submit(rfi, v.caller()).andExpect(status().isConflict());
        withdraw(rfi, v.caller()).andExpect(status().isConflict());
        assertThat(staffList(rfi).get(0).get("submittedJson").asText()).contains("hello");
    }

    @Test
    void atOrAfterCloseAtExactly_409_justBeforeIsAccepted() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        Instant closeAt = jdbc.queryForObject("select close_at from rfis where id = ?", java.sql.Timestamp.class, rfi)
                .toInstant();
        clock.fixed = closeAt.minusMillis(1);
        save(rfi, v.caller(), ANSWERS).andExpect(status().isOk());
        submit(rfi, v.caller()).andExpect(status().isOk());

        for (Instant at : List.of(closeAt, closeAt.plusMillis(1), closeAt.plus(Duration.ofDays(1)))) {
            clock.fixed = at;
            String m = body(save(rfi, v.caller(), "{\"q1\":\"late\"}").andExpect(status().isConflict()))
                    .get("message").asText();
            assertThat(m).isEqualTo("The response deadline has passed");
            submit(rfi, v.caller()).andExpect(status().isConflict());
            withdraw(rfi, v.caller()).andExpect(status().isConflict());
        }
        assertThat(own(rfi, v).get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(own(rfi, v).get("draftJson").asText()).contains("hello");
    }

    // ---- attachments

    @Test
    void vendorAttachmentDelete_409WhileReferencedByDraftOrSubmitted() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        byte[] pdf = "%PDF-1.4\n%test\n".getBytes();
        String res = mvc.perform(multipart("/api/vendor/rfis/" + rfi + "/response/attachments")
                .file(new MockMultipartFile("file", "a.pdf", "application/pdf", pdf)).with(v.caller()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String file = json.readTree(res).get("fileId").asText();
        String withFile = "{\"q1\":[{\"name\":\"a.pdf\",\"content\":\"attachment:" + file + "\"}]}";
        String del = "/api/vendor/rfis/" + rfi + "/response/attachments/" + file;

        save(rfi, v.caller(), withFile).andExpect(status().isOk());
        mvc.perform(delete(del).with(v.caller())).andExpect(status().isConflict()); // draft refers to it
        submit(rfi, v.caller()).andExpect(status().isOk());
        save(rfi, v.caller(), "{\"q1\":[]}").andExpect(status().isOk()); // draft no longer does
        mvc.perform(delete(del).with(v.caller())).andExpect(status().isConflict()); // submitted still does
        submit(rfi, v.caller()).andExpect(status().isOk());
        mvc.perform(delete(del).with(v.caller())).andExpect(status().isNoContent());
    }

    // ---- concurrency

    @Test
    void concurrentDoubleSubmit_isIdempotent_oneFirstSubmission() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        save(rfi, v.caller(), ANSWERS).andExpect(status().isOk());
        mail.reset();
        int n = 6;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                results.add(pool.submit(() -> submit(rfi, v.caller()).andReturn().getResponse().getStatus()));
            }
            for (Future<Integer> f : results) {
                assertThat(f.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from rfi_responses where rfi_id = ?", Integer.class, rfi))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where action = 'RESPONSE_SUBMITTED' "
                + "and detail->>'rfiId' = ? and detail->>'firstSubmission' = 'true'", Integer.class, rfi.toString()))
                .isEqualTo(1);
        assertThat(mail.sentTo(email(v))).hasSize(n); // every submit confirms
        assertThat(mail.sentTo("sub-wf-sme@example.com")).hasSize(1);
        assertThat(staffList(rfi)).hasSize(1);
    }

    // ---- dashboard, visibility, roles

    @Test
    void dashboard_showsStatusAndSubmittedAt() throws Exception {
        UUID r1 = publishedRfi();
        UUID r2 = publishedRfi();
        TestVendor v = qualified();
        save(r1, v.caller(), ANSWERS).andExpect(status().isOk());
        save(r2, v.caller(), ANSWERS).andExpect(status().isOk());
        submit(r2, v.caller()).andExpect(status().isOk());
        JsonNode list = body(mvc.perform(get("/api/vendor/responses").with(v.caller())).andExpect(status().isOk()));
        assertThat(list.get(0).get("rfiId").asText()).isEqualTo(r2.toString());
        assertThat(list.get(0).get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(list.get(0).get("submittedAt").isNull()).isFalse();
        assertThat(list.get(1).get("status").asText()).isEqualTo("DRAFT");
        assertThat(list.get(1).get("submittedAt").isNull()).isTrue();
    }

    @Test
    void visibilityAndRoleMatrix() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor a = qualified();
        TestVendor b = qualified();
        save(rfi, a.caller(), "{\"q1\":\"A-DRAFT\"}").andExpect(status().isOk());
        submit(rfi, a.caller()).andExpect(status().isOk());
        save(rfi, a.caller(), "{\"q1\":\"A-NEWER-DRAFT\"}").andExpect(status().isOk());

        // another vendor: nothing of A's, and no way to act on it
        mvc.perform(get("/api/vendor/rfis/" + rfi + "/response").with(b.caller())).andExpect(status().isNotFound());
        withdraw(rfi, b.caller()).andExpect(status().isNotFound());
        assertThat(mvc.perform(get("/api/vendor/responses").with(b.caller())).andReturn().getResponse()
                .getContentAsString()).doesNotContain("A-DRAFT").doesNotContain(rfi.toString());
        mvc.perform(get("/api/vendor/responses/" + rfi).with(b.caller())).andExpect(status().isNotFound());

        // unqualified vendors: 404 on every write
        for (String st : List.of("REGISTERED", "DOCS_SUBMITTED", "REJECTED", "EXPIRED")) {
            TestVendor u = newVendor("sub-sub-unq-" + st + UUID.randomUUID(), st);
            submit(rfi, u.caller()).andExpect(status().isNotFound());
            withdraw(rfi, u.caller()).andExpect(status().isNotFound());
        }
        // unpublished or unknown RFI: 404
        submit(UUID.randomUUID(), a.caller()).andExpect(status().isNotFound());
        withdraw(UUID.randomUUID(), a.caller()).andExpect(status().isNotFound());

        // staff never see the draft, only the submitted version; staff cannot use vendor endpoints
        String staff = mvc.perform(get("/api/rfis/" + rfi + "/responses").with(legal())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(staff).contains("A-DRAFT").doesNotContain("A-NEWER-DRAFT");
        submit(rfi, sme()).andExpect(status().isForbidden());
        withdraw(rfi, legal()).andExpect(status().isForbidden());
        mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/submit")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/withdraw")).andExpect(status().isUnauthorized());
    }
}
