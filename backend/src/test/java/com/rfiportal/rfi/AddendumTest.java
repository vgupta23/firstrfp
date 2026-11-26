package com.rfiportal.rfi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.audit.AuditLog;
import com.rfiportal.audit.AuditService;
import com.rfiportal.files.FakeVirusScanner;
import com.rfiportal.notify.DomainEvents.AddendumPublished;
import com.rfiportal.notify.FakeKeycloakAdminClient;
import com.rfiportal.notify.RecordingMailSender;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@RecordApplicationEvents
class AddendumTest extends WorkflowTestSupport {

    static final byte[] PDF = "%PDF-1.7\n%addendum\n".getBytes(StandardCharsets.US_ASCII);

    @Autowired AuditService audit;
    @Autowired ApplicationEvents events;
    @Autowired RecordingMailSender mail;
    @Autowired FakeKeycloakAdminClient keycloak;
    @Autowired FakeVirusScanner scanner;

    @BeforeEach
    void reset() {
        mail.reset();
        keycloak.reset();
    }

    @AfterEach
    void resetScanner() { scanner.reset(); }

    private static Instant in(Duration d) { return Instant.now().plus(d).truncatedTo(ChronoUnit.MILLIS); }

    // ---- helpers

    private ResultActions create(UUID rfi, RequestPostProcessor who, String title, String body, Instant newCloseAt)
            throws Exception {
        Map<String, Object> m = new java.util.HashMap<>();
        m.put("title", title);
        m.put("body", body);
        if (newCloseAt != null) {
            m.put("newCloseAt", newCloseAt.toString());
        }
        return mvc.perform(post("/api/rfis/" + rfi + "/addenda").with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(m)));
    }

    private UUID draft(UUID rfi, Instant newCloseAt) throws Exception {
        return idOf(create(rfi, sme(), "Clarification", "Line one\nLine two", newCloseAt).andExpect(status().isCreated()));
    }

    private UUID idOf(ResultActions r) throws Exception {
        return UUID.fromString(json.readTree(r.andReturn().getResponse().getContentAsString()).get("id").asText());
    }

    private ResultActions act(String path, RequestPostProcessor who) throws Exception {
        return mvc.perform(post("/api/addenda/" + path).with(who));
    }

    private ResultActions returnIt(UUID id, RequestPostProcessor who, String comment) throws Exception {
        return mvc.perform(post("/api/addenda/" + id + "/return").with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(comment == null ? Map.of() : Map.of("comment", comment))));
    }

    private ResultActions edit(UUID id, RequestPostProcessor who, String title, String body, Instant newCloseAt)
            throws Exception {
        Map<String, Object> m = new java.util.HashMap<>();
        m.put("title", title);
        m.put("body", body);
        if (newCloseAt != null) {
            m.put("newCloseAt", newCloseAt.toString());
        }
        return mvc.perform(put("/api/addenda/" + id).with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(m)));
    }

    private JsonNode list(UUID rfi, RequestPostProcessor who) throws Exception {
        return json.readTree(mvc.perform(get("/api/rfis/" + rfi + "/addenda").with(who)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private UUID published(UUID rfi, Instant newCloseAt) throws Exception {
        UUID a = draft(rfi, newCloseAt);
        act(a + "/submit", sme()).andExpect(status().isOk());
        act(a + "/approve", legal()).andExpect(status().isOk());
        return a;
    }

    private TestVendor qualified() { return newVendor("sub-ad-" + UUID.randomUUID(), "QUALIFIED"); }

    private String addendumStatus(UUID id) {
        return jdbc.queryForObject("select status from addenda where id = ?", String.class, id);
    }

    private Instant closeAt(UUID rfi) {
        return jdbc.queryForObject("select close_at from rfis where id = ?", java.sql.Timestamp.class, rfi).toInstant();
    }

    private ResultActions upload(UUID addendum, RequestPostProcessor who, byte[] bytes) throws Exception {
        return mvc.perform(multipart("/api/addenda/" + addendum + "/attachments")
                .file(new MockMultipartFile("file", "plan.pdf", "application/pdf", bytes)).with(who));
    }

    // ---- creation

    @Test
    void smeCanOnlyCreateAddendumOnPublishedRfi() throws Exception {
        UUID draftRfi = newRfiWithSurvey();
        create(draftRfi, sme(), "T", "B", null).andExpect(status().isConflict());

        UUID rfi = publishedRfi();
        create(rfi, otherSme(), "T", "B", null).andExpect(status().isForbidden());
        create(rfi, legal(), "T", "B", null).andExpect(status().isForbidden());
        create(rfi, qualified().caller(), "T", "B", null).andExpect(status().isForbidden());
        create(UUID.randomUUID(), sme(), "T", "B", null).andExpect(status().isNotFound());

        create(rfi, sme(), "First", "<b>text</b>", null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value(1)).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.body").value("<b>text</b>"));
        create(rfi, sme(), "Second", "B", null).andExpect(status().isCreated()).andExpect(jsonPath("$.number").value(2));

        UUID id = UUID.fromString(list(rfi, sme()).get(0).get("id").asText());
        assertThat(audit.history("ADDENDUM", id)).extracting(AuditLog::getAction).contains("ADDENDUM_CREATED");

        mvc.perform(post("/api/rfis/" + rfi + "/close").with(sme())).andExpect(status().isOk());
        create(rfi, sme(), "Late", "B", null).andExpect(status().isConflict());
    }

    @Test
    void validation_titleBodyAndDeadlineRules() throws Exception {
        UUID rfi = publishedRfi();
        create(rfi, sme(), " ", "B", null).andExpect(status().isBadRequest());
        create(rfi, sme(), "T", " ", null).andExpect(status().isBadRequest());
        create(rfi, sme(), "x".repeat(201), "B", null).andExpect(status().isBadRequest());
        create(rfi, sme(), "x".repeat(200), "B", null).andExpect(status().isCreated());
        create(rfi, sme(), "T", "y".repeat(20_001), null).andExpect(status().isBadRequest());
        create(rfi, sme(), "T", "y".repeat(20_000), null).andExpect(status().isCreated());
        create(rfi, sme(), "T", "B", in(Duration.ofDays(1))).andExpect(status().isBadRequest()); // earlier than current
        create(rfi, sme(), "T", "B", in(Duration.ofDays(-1))).andExpect(status().isBadRequest());
        create(rfi, sme(), "T", "B", in(Duration.ofDays(31))).andExpect(status().isCreated());
    }

    // ---- approve

    @Test
    void legalApproval_publishesAndExtendsDeadline() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        jdbc.update("insert into reminder_log (rfi_id, vendor_id, kind, sent_at) values (?,?,?,now())", rfi, v.vendorId(), "3D");
        Instant later = in(Duration.ofDays(60));
        UUID a = draft(rfi, later);
        act(a + "/submit", sme()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LEGAL_REVIEW"));
        assertThat(closeAt(rfi)).isNotEqualTo(later);

        act(a + "/approve", legal()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));

        assertThat(addendumStatus(a)).isEqualTo("PUBLISHED");
        assertThat(closeAt(rfi)).isEqualTo(later);
        assertThat(jdbc.queryForObject("select count(*) from reminder_log where rfi_id = ?", Integer.class, rfi)).isZero();
        List<AuditLog> rfiAudit = audit.history("RFI", rfi);
        assertThat(rfiAudit).extracting(AuditLog::getAction).contains("RFI_DEADLINE_EXTENDED");
        AuditLog ext = rfiAudit.stream().filter(x -> x.getAction().equals("RFI_DEADLINE_EXTENDED")).findFirst().orElseThrow();
        assertThat(ext.getDetail().get("to")).isEqualTo(later.toString());
        List<AuditLog> aud = audit.history("ADDENDUM", a);
        assertThat(aud).extracting(AuditLog::getAction)
                .containsExactly("ADDENDUM_CREATED", "ADDENDUM_SUBMITTED", "ADDENDUM_APPROVED");
        AuditLog approved = aud.get(2);
        assertThat(approved.getActorId()).isNotNull();
        assertThat(approved.getDetail()).containsEntry("number", 1).containsEntry("newCloseAt", later.toString())
                .containsEntry("from", "LEGAL_REVIEW").containsEntry("to", "PUBLISHED");
        assertThat(events.stream(AddendumPublished.class).filter(e -> e.addendumId().equals(a)).count()).isEqualTo(1);
    }

    @Test
    void approvalWithoutNewCloseAt_leavesDeadlineAlone() throws Exception {
        UUID rfi = publishedRfi();
        Instant before = closeAt(rfi);
        published(rfi, null);
        assertThat(closeAt(rfi)).isEqualTo(before);
        assertThat(audit.history("RFI", rfi)).extracting(AuditLog::getAction).doesNotContain("RFI_DEADLINE_EXTENDED");
    }

    @Test
    void earlierNewCloseAt_409AtApprovalTime_whenExtendedByOthersMeanwhile() throws Exception {
        UUID rfi = publishedRfi();
        Instant proposed = in(Duration.ofDays(40));
        UUID a = draft(rfi, proposed);
        act(a + "/submit", sme()).andExpect(status().isOk());
        // somebody else extends beyond the proposal between submit and approve
        Instant other = in(Duration.ofDays(50));
        mvc.perform(post("/api/rfis/" + rfi + "/extend").with(sme()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("closeAt", other.toString())))).andExpect(status().isOk());

        act(a + "/approve", legal()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The new deadline must be later than the current one"));
        assertThat(addendumStatus(a)).isEqualTo("LEGAL_REVIEW");
        assertThat(closeAt(rfi)).isEqualTo(other);
        assertThat(audit.history("ADDENDUM", a)).extracting(AuditLog::getAction).doesNotContain("ADDENDUM_APPROVED");
    }

    @Test
    void newCloseAtInThePastAtApproval_409() throws Exception {
        UUID rfi = publishedRfi();
        UUID a = draft(rfi, in(Duration.ofDays(40)));
        act(a + "/submit", sme()).andExpect(status().isOk());
        jdbc.update("update addenda set new_close_at = ? where id = ?", java.sql.Timestamp.from(in(Duration.ofDays(-2))), a);
        act(a + "/approve", legal()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The deadline must be in the future"));
        assertThat(addendumStatus(a)).isEqualTo("LEGAL_REVIEW");
    }

    @Test
    void approveAfterRfiClosed_409() throws Exception {
        UUID rfi = publishedRfi();
        UUID a = draft(rfi, null);
        act(a + "/submit", sme()).andExpect(status().isOk());
        mvc.perform(post("/api/rfis/" + rfi + "/close").with(sme())).andExpect(status().isOk());
        act(a + "/approve", legal()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("RFI is no longer open"));
        assertThat(addendumStatus(a)).isEqualTo("LEGAL_REVIEW");
    }

    @Test
    void submitAfterRfiClosed_409() throws Exception {
        UUID rfi = publishedRfi();
        UUID a = draft(rfi, null);
        mvc.perform(post("/api/rfis/" + rfi + "/close").with(sme())).andExpect(status().isOk());
        act(a + "/submit", sme()).andExpect(status().isConflict());
    }

    @Test
    void rfiQuestionsUnchangedAfterAddendum() throws Exception {
        UUID rfi = publishedRfi();
        String surveyBefore = jdbc.queryForObject("select survey_json::text from rfis where id = ?", String.class, rfi);
        int versionsBefore = jdbc.queryForObject("select count(*) from rfi_versions where rfi_id = ?", Integer.class, rfi);
        String frozenBefore = jdbc.queryForObject(
                "select survey_json::text from rfi_versions where rfi_id = ? order by version_no desc limit 1", String.class, rfi);
        published(rfi, in(Duration.ofDays(45)));
        String surveyAfter = jdbc.queryForObject("select survey_json::text from rfis where id = ?", String.class, rfi);
        assertThat(surveyAfter).isEqualTo(surveyBefore);
        assertThat(jdbc.queryForObject("select count(*) from rfi_versions where rfi_id = ?", Integer.class, rfi))
                .isEqualTo(versionsBefore);
        assertThat(jdbc.queryForObject(
                "select survey_json::text from rfi_versions where rfi_id = ? order by version_no desc limit 1", String.class, rfi))
                .isEqualTo(frozenBefore);
        assertThat(jdbc.queryForObject("select status from rfis where id = ?", String.class, rfi)).isEqualTo("PUBLISHED");
    }

    // ---- return / edit / delete

    @Test
    void returnFlow_commentRequired_thenEditAndResubmit() throws Exception {
        UUID rfi = publishedRfi();
        UUID a = draft(rfi, null);
        act(a + "/submit", sme()).andExpect(status().isOk());
        returnIt(a, legal(), null).andExpect(status().isBadRequest());
        returnIt(a, legal(), "  ").andExpect(status().isBadRequest());
        returnIt(a, legal(), "x".repeat(4001)).andExpect(status().isBadRequest());
        returnIt(a, sme(), "no").andExpect(status().isForbidden());
        returnIt(a, legal(), "Please clarify section 2").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.returnComment").value("Please clarify section 2"));
        assertThat(audit.history("ADDENDUM", a)).extracting(AuditLog::getAction).contains("ADDENDUM_RETURNED");

        edit(a, sme(), "Revised", "Better text", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Revised"));
        act(a + "/submit", sme()).andExpect(status().isOk());
        act(a + "/approve", legal()).andExpect(status().isOk());
        edit(a, sme(), "Again", "x", null).andExpect(status().isConflict());
    }

    @Test
    void notificationsToStaff_submitToLegal_returnToCreator_approveToCreator() throws Exception {
        keycloak.setLegalEmails(List.of("legal1@example.com", "LEGAL1@example.com", "legal2@example.com"));
        UUID rfi = publishedRfi();
        UUID a = draft(rfi, null);
        mail.reset();
        act(a + "/submit", sme()).andExpect(status().isOk());
        assertThat(mail.recipients()).containsExactlyInAnyOrder("legal1@example.com", "legal2@example.com");
        assertThat(mail.sent().get(0).getSubject()).startsWith("[RFI Portal] Addendum 1 for RFI-");
        mail.reset();
        returnIt(a, legal(), "Needs work").andExpect(status().isOk());
        assertThat(mail.recipients()).containsExactly("sub-wf-sme@example.com");
        assertThat(mail.sent().get(0).getText()).contains("Needs work");
        mail.reset();
        act(a + "/submit", sme()).andExpect(status().isOk());
        mail.reset();
        act(a + "/approve", legal()).andExpect(status().isOk());
        assertThat(mail.sentTo("sub-wf-sme@example.com")).hasSize(1);
    }

    @Test
    void deleteOnlyDraft_byOwner_withAudit() throws Exception {
        UUID rfi = publishedRfi();
        UUID a = draft(rfi, null);
        mvc.perform(delete("/api/addenda/" + a).with(otherSme())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/addenda/" + a).with(legal())).andExpect(status().isForbidden());
        upload(a, sme(), PDF).andExpect(status().isCreated());
        mvc.perform(delete("/api/addenda/" + a).with(sme())).andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from addenda where id = ?", Integer.class, a)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from attachments where owner_id = ?", Integer.class, a)).isZero();
        assertThat(audit.history("ADDENDUM", a)).extracting(AuditLog::getAction).contains("ADDENDUM_DELETED");
        mvc.perform(delete("/api/addenda/" + a).with(sme())).andExpect(status().isNotFound());

        UUID b = draft(rfi, null);
        act(b + "/submit", sme()).andExpect(status().isOk());
        mvc.perform(delete("/api/addenda/" + b).with(sme())).andExpect(status().isConflict());
    }

    // ---- role / state matrix

    @Test
    void roleAndStateMatrix() throws Exception {
        UUID rfi = publishedRfi();
        UUID a = draft(rfi, null);
        UUID missing = UUID.randomUUID();
        TestVendor v = qualified();

        // unknown ids -> 404 for the permitted role
        act(missing + "/submit", sme()).andExpect(status().isNotFound());
        act(missing + "/approve", legal()).andExpect(status().isNotFound());
        returnIt(missing, legal(), "c").andExpect(status().isNotFound());
        edit(missing, sme(), "t", "b", null).andExpect(status().isNotFound());
        mvc.perform(delete("/api/addenda/" + missing).with(sme())).andExpect(status().isNotFound());

        // wrong role -> 403
        act(a + "/submit", otherSme()).andExpect(status().isForbidden());
        act(a + "/submit", legal()).andExpect(status().isForbidden());
        act(a + "/submit", v.caller()).andExpect(status().isForbidden());
        act(a + "/approve", sme()).andExpect(status().isForbidden());
        act(a + "/approve", v.caller()).andExpect(status().isForbidden());
        edit(a, otherSme(), "t", "b", null).andExpect(status().isForbidden());
        edit(a, legal(), "t", "b", null).andExpect(status().isForbidden());
        edit(a, v.caller(), "t", "b", null).andExpect(status().isForbidden());

        // wrong state on a DRAFT -> 409
        act(a + "/approve", legal()).andExpect(status().isConflict());
        returnIt(a, legal(), "c").andExpect(status().isConflict());

        act(a + "/submit", sme()).andExpect(status().isOk());
        // wrong state on LEGAL_REVIEW
        act(a + "/submit", sme()).andExpect(status().isConflict());
        edit(a, sme(), "t", "b", null).andExpect(status().isConflict());

        act(a + "/approve", legal()).andExpect(status().isOk());
        // wrong state on PUBLISHED
        act(a + "/submit", sme()).andExpect(status().isConflict());
        act(a + "/approve", legal()).andExpect(status().isConflict());
        returnIt(a, legal(), "c").andExpect(status().isConflict());
        edit(a, sme(), "t", "b", null).andExpect(status().isConflict());
        mvc.perform(delete("/api/addenda/" + a).with(sme())).andExpect(status().isConflict());
    }

    @Test
    void concurrentCreates_getUniqueSequentialNumbers() throws Exception {
        UUID rfi = publishedRfi();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> fs = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                String title = "T" + i;
                Callable<Integer> c = () -> json.readTree(create(rfi, sme(), title, "B", null).andExpect(status().isCreated())
                        .andReturn().getResponse().getContentAsString()).get("number").asInt();
                fs.add(pool.submit(c));
            }
            Set<Integer> numbers = new TreeSet<>();
            for (Future<Integer> f : fs) {
                numbers.add(f.get());
            }
            assertThat(numbers).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- listing / visibility

    @Test
    void vendorSeesOnlyPublishedAddenda() throws Exception {
        UUID rfi = publishedRfi();
        UUID pub = published(rfi, null);
        UUID drafted = draft(rfi, null);
        UUID inReview = draft(rfi, null);
        act(inReview + "/submit", sme()).andExpect(status().isOk());
        UUID returned = draft(rfi, null);
        act(returned + "/submit", sme()).andExpect(status().isOk());
        returnIt(returned, legal(), "secret comment").andExpect(status().isOk());
        TestVendor v = qualified();

        JsonNode staff = list(rfi, sme());
        assertThat(staff).hasSize(4);
        assertThat(staff.get(0).has("createdBy")).isTrue();
        assertThat(list(rfi, legal())).hasSize(4);
        assertThat(list(rfi, admin())).hasSize(4);
        assertThat(staff.get(3).get("returnComment").asText()).isEqualTo("secret comment");

        JsonNode vendor = list(rfi, v.caller());
        assertThat(vendor).hasSize(1);
        JsonNode one = vendor.get(0);
        Set<String> fields = new TreeSet<>();
        one.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("number", "title", "body", "newCloseAt", "publishedAt", "attachments");
        assertThat(one.get("number").asInt()).isEqualTo(1);
        assertThat(one.get("body").asText()).isEqualTo("Line one\nLine two");
        assertThat(mvc.perform(get("/api/rfis/" + rfi + "/addenda").with(v.caller())).andReturn().getResponse()
                .getContentAsString()).doesNotContain("secret comment").doesNotContain(drafted.toString());
        assertThat(pub).isNotNull();
    }

    @Test
    void unqualifiedVendor404_andInvisibleRfis404() throws Exception {
        UUID rfi = publishedRfi();
        published(rfi, null);
        for (String st : List.of("REGISTERED", "DOCS_SUBMITTED", "REJECTED", "EXPIRED")) {
            TestVendor v = newVendor("sub-ad-" + st + UUID.randomUUID(), st);
            mvc.perform(get("/api/rfis/" + rfi + "/addenda").with(v.caller())).andExpect(status().isNotFound());
        }
        TestVendor q = qualified();
        UUID draftRfi = newRfiWithSurvey();
        mvc.perform(get("/api/rfis/" + draftRfi + "/addenda").with(q.caller())).andExpect(status().isNotFound());
        mvc.perform(get("/api/rfis/" + UUID.randomUUID() + "/addenda").with(q.caller())).andExpect(status().isNotFound());
        mvc.perform(get("/api/rfis/" + UUID.randomUUID() + "/addenda").with(sme())).andExpect(status().isNotFound());
    }

    @Test
    void closedRfi_addendaVisibleOnlyToVendorsWithAResponse() throws Exception {
        UUID rfi = publishedRfi();
        published(rfi, null);
        TestVendor responder = qualified();
        TestVendor other = qualified();
        jdbc.update("insert into rfi_responses (id, rfi_id, vendor_id, status, draft_json, submitted_json, submitted_at, updated_at)"
                + " values (?,?,?, 'SUBMITTED', '{}'::jsonb, '{}'::jsonb, now(), now())",
                UUID.randomUUID(), rfi, responder.vendorId());
        mvc.perform(post("/api/rfis/" + rfi + "/close").with(sme())).andExpect(status().isOk());
        assertThat(list(rfi, responder.caller())).hasSize(1);
        mvc.perform(get("/api/rfis/" + rfi + "/addenda").with(other.caller())).andExpect(status().isNotFound());
    }

    // ---- email

    @Test
    void addendumPublished_emailsQualifiedVendors() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor q1 = qualified();
        TestVendor q2 = qualified();
        TestVendor pending = newVendor("sub-ad-pend-" + UUID.randomUUID(), "REGISTERED");
        UUID a = draft(rfi, in(Duration.ofDays(70)));
        act(a + "/submit", sme()).andExpect(status().isOk());
        mail.reset();
        act(a + "/approve", legal()).andExpect(status().isOk());

        List<String> expected = jdbc.queryForList(
                "select distinct lower(u.email) from vendors v join users u on u.id = v.user_id where v.status = 'QUALIFIED'", String.class);
        List<String> got = mail.recipients().stream().map(String::toLowerCase).toList();
        assertThat(got).containsAll(expected);
        String number = jdbc.queryForObject("select rfi_number from rfis where id = ?", String.class, rfi);
        SimpleMailMessage m = mail.sentTo(emailOf(q1)).get(0);
        assertThat(m.getSubject()).isEqualTo("[RFI Portal] Addendum 1 for " + number);
        assertThat(m.getText()).contains(number).contains("Workflow RFI").contains("Clarification")
                .contains("Line one\nLine two").contains(in(Duration.ofDays(70)).toString().substring(0, 10))
                .contains("/vendor/rfis/" + rfi);
        assertThat(mail.sentTo(emailOf(pending))).isEmpty();
        assertThat(mail.sentTo(emailOf(q2))).hasSize(1);
        assertThat(mail.sent()).allSatisfy(x -> assertThat(x.getTo()).hasSize(1));
        // creator is told as well (not as a vendor email)
        assertThat(mail.sentTo("sub-wf-sme@example.com")).hasSize(1);
    }

    @Test
    void mailFailureForOneVendor_doesNotBlockOthers_andApprovalStands() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor bad = qualified();
        TestVendor good = qualified();
        UUID a = draft(rfi, null);
        act(a + "/submit", sme()).andExpect(status().isOk());
        mail.reset();
        mail.failFor(emailOf(bad));
        ch.qos.logback.classic.Logger log = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory
                .getLogger(com.rfiportal.notify.NotificationService.class);
        boolean additive = log.isAdditive();
        log.setAdditive(false); // the expected ERROR log is captured, not printed
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> captured =
                new ch.qos.logback.core.read.ListAppender<>();
        captured.start();
        log.addAppender(captured);
        try {
            act(a + "/approve", legal()).andExpect(status().isOk());
        } finally {
            log.detachAppender(captured);
            log.setAdditive(additive);
        }
        assertThat(captured.list).hasSize(1);
        assertThat(captured.list.get(0).getFormattedMessage()).doesNotContain("@");
        assertThat(addendumStatus(a)).isEqualTo("PUBLISHED");
        assertThat(mail.sentTo(emailOf(good))).hasSize(1);
        assertThat(mail.sentTo(emailOf(bad))).isEmpty();
    }

    private String emailOf(TestVendor v) { return users.findById(v.userId()).orElseThrow().getEmail(); }

    // ---- attachments

    @Test
    void attachments_stagedWhileDraft_vendorDownloadsOnlyAfterPublish() throws Exception {
        UUID rfi = publishedRfi();
        UUID a = draft(rfi, null);
        TestVendor v = qualified();
        TestVendor unq = newVendor("sub-ad-unq-" + UUID.randomUUID(), "REGISTERED");

        upload(a, otherSme(), PDF).andExpect(status().isForbidden());
        upload(a, legal(), PDF).andExpect(status().isForbidden());
        upload(a, v.caller(), PDF).andExpect(status().isForbidden());
        upload(UUID.randomUUID(), sme(), PDF).andExpect(status().isNotFound());
        UUID att = idOf(upload(a, sme(), PDF).andExpect(status().isCreated()));

        JsonNode staff = list(rfi, sme());
        assertThat(staff.get(0).get("attachments")).hasSize(1);
        assertThat(staff.get(0).get("attachments").get(0).get("name").asText()).isEqualTo("plan.pdf");
        assertThat(staff.get(0).get("attachments").get(0).get("size").asLong()).isEqualTo(PDF.length);
        mvc.perform(get("/api/attachments/" + att).with(sme())).andExpect(status().isOk());
        mvc.perform(get("/api/attachments/" + att).with(legal())).andExpect(status().isOk());
        mvc.perform(get("/api/attachments/" + att).with(v.caller())).andExpect(status().isNotFound());

        act(a + "/submit", sme()).andExpect(status().isOk());
        upload(a, sme(), PDF).andExpect(status().isConflict());
        mvc.perform(delete("/api/addenda/" + a + "/attachments/" + att).with(sme())).andExpect(status().isConflict());
        mvc.perform(get("/api/attachments/" + att).with(v.caller())).andExpect(status().isNotFound());

        act(a + "/approve", legal()).andExpect(status().isOk());
        mvc.perform(get("/api/attachments/" + att).with(v.caller())).andExpect(status().isOk());
        mvc.perform(get("/api/attachments/" + att).with(unq.caller())).andExpect(status().isNotFound());
        assertThat(list(rfi, v.caller()).get(0).get("attachments").get(0).get("id").asText()).isEqualTo(att.toString());
    }

    @Test
    void attachments_deleteWhileDraft_maxTen_andScanningApplies() throws Exception {
        UUID rfi = publishedRfi();
        UUID a = draft(rfi, null);
        upload(a, sme(), withMarker(PDF)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The file was rejected because it contains malware"));
        scanner.down = true;
        upload(a, sme(), PDF).andExpect(status().isServiceUnavailable());
        scanner.down = false;
        assertThat(jdbc.queryForObject("select count(*) from attachments where owner_id = ?", Integer.class, a)).isZero();

        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ids.add(idOf(upload(a, sme(), PDF).andExpect(status().isCreated())));
        }
        upload(a, sme(), PDF).andExpect(status().isBadRequest());
        mvc.perform(delete("/api/addenda/" + a + "/attachments/" + ids.get(0)).with(otherSme())).andExpect(status().isForbidden());
        mvc.perform(delete("/api/addenda/" + a + "/attachments/" + ids.get(0)).with(sme())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/addenda/" + a + "/attachments/" + ids.get(0)).with(sme())).andExpect(status().isNotFound());
        upload(a, sme(), PDF).andExpect(status().isCreated());
    }

    private static byte[] withMarker(byte[] base) {
        byte[] m = FakeVirusScanner.MARKER.getBytes(StandardCharsets.US_ASCII);
        byte[] out = java.util.Arrays.copyOf(base, base.length + m.length);
        System.arraycopy(m, 0, out, base.length, m.length);
        return out;
    }
}
