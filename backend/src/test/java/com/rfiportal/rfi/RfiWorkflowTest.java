package com.rfiportal.rfi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.audit.AuditLog;
import com.rfiportal.audit.AuditService;
import com.rfiportal.notify.DomainEvents;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

@RecordApplicationEvents
class RfiWorkflowTest extends WorkflowTestSupport {

    @Autowired AuditService audit;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationEvents events;

    private int versions(UUID id) {
        return jdbc.queryForObject("select count(*) from rfi_versions where rfi_id = ?", Integer.class, id);
    }

    @Test
    void happyPath_draftToClosed_recordsAuditAtEachStep() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LEGAL_REVIEW"));
        act(id, "approve", legal()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        act(id, "publish", sme()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PUBLISHED"));
        act(id, "close", sme()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLOSED"));

        List<AuditLog> h = audit.history("RFI", id);
        assertThat(h).extracting(AuditLog::getAction).containsSubsequence(
                "RFI_CREATED", "RFI_SURVEY_UPDATED", "RFI_SUBMITTED", "RFI_APPROVED", "RFI_PUBLISHED", "RFI_CLOSED");
        AuditLog submitted = h.stream().filter(a -> a.getAction().equals("RFI_SUBMITTED")).findFirst().orElseThrow();
        assertThat(submitted.getDetail()).containsEntry("from", "DRAFT").containsEntry("to", "LEGAL_REVIEW");
        AuditLog closed = h.stream().filter(a -> a.getAction().equals("RFI_CLOSED")).findFirst().orElseThrow();
        assertThat(closed.getDetail()).containsEntry("from", "PUBLISHED").containsEntry("to", "CLOSED");
        AuditLog approved = h.stream().filter(a -> a.getAction().equals("RFI_APPROVED")).findFirst().orElseThrow();
        assertThat(approved.getDetail()).containsEntry("from", "LEGAL_REVIEW").containsEntry("to", "APPROVED")
                .containsEntry("versionNo", 1);

        assertThat(events.stream(DomainEvents.RfiSubmitted.class).filter(e -> e.rfiId().equals(id))).hasSize(1);
        assertThat(events.stream(DomainEvents.RfiApproved.class).filter(e -> e.rfiId().equals(id))).hasSize(1);
        assertThat(events.stream(DomainEvents.RfiPublished.class).filter(e -> e.rfiId().equals(id))).hasSize(1);
        assertThat(events.stream(DomainEvents.RfiClosed.class).filter(e -> e.rfiId().equals(id))).hasSize(1);

        assertThat(jdbc.queryForObject("select published_at from rfis where id=?", java.sql.Timestamp.class, id)).isNotNull();
        assertThat(jdbc.queryForObject("select closed_at from rfis where id=?", java.sql.Timestamp.class, id)).isNotNull();

        String hist = mvc.perform(get("/api/rfis/" + id + "/history").with(sme()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(hist)).hasSize(h.size());
    }

    @Test
    void submitWithNoQuestions_400() throws Exception {
        UUID id = newRfi();
        act(id, "submit", sme()).andExpect(status().isBadRequest());
        putSurvey(id, sme(), "{\"pages\":[{\"name\":\"p\",\"elements\":[]}]}").andExpect(status().isOk());
        act(id, "submit", sme()).andExpect(status().isBadRequest());
        putSurvey(id, sme(), "{\"elements\":[{\"type\":\"paneldynamic\",\"name\":\"pd\",\"templateElements\":[]}]}")
                .andExpect(status().isOk());
        act(id, "submit", sme()).andExpect(status().isBadRequest());
        assertThat(audit.history("RFI", id)).extracting(AuditLog::getAction).doesNotContain("RFI_SUBMITTED");
    }

    @Test
    void submitWithRootOrTemplateQuestions_ok() throws Exception {
        UUID a = newRfi();
        putSurvey(a, sme(), "{\"elements\":[{\"type\":\"text\",\"name\":\"r\"}]}").andExpect(status().isOk());
        act(a, "submit", sme()).andExpect(status().isOk());
        UUID b = newRfi();
        putSurvey(b, sme(), "{\"elements\":[{\"type\":\"paneldynamic\",\"name\":\"pd\",\"templateElements\":"
                + "[{\"type\":\"text\",\"name\":\"t\"}]}]}").andExpect(status().isOk());
        act(b, "submit", sme()).andExpect(status().isOk());
    }

    @Test
    void submitFromApproved_409_statusAndAuditUnchanged() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "approve", legal()).andExpect(status().isOk());
        int before = audit.history("RFI", id).size();
        act(id, "submit", sme()).andExpect(status().isConflict());
        assertThat(audit.history("RFI", id)).hasSize(before);
        mvc.perform(get("/api/rfis/" + id).with(sme())).andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void returnCommentTooLong_400() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        ret(id, legal(), "x".repeat(4001)).andExpect(status().isBadRequest());
    }

    @Test
    void smeCannotApprove_403() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "approve", sme()).andExpect(status().isForbidden());
        ret(id, sme(), "no").andExpect(status().isForbidden());
    }

    @Test
    void legalCannotPublish_403() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "approve", legal()).andExpect(status().isOk());
        act(id, "publish", legal()).andExpect(status().isForbidden());
        act(id, "close", legal()).andExpect(status().isForbidden());
        act(id, "submit", legal()).andExpect(status().isForbidden());
    }

    @Test
    void nonOwnerSme_cannotTransition_403_butCanView() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", otherSme()).andExpect(status().isForbidden());
        mvc.perform(get("/api/rfis/" + id).with(otherSme())).andExpect(status().isOk());
        mvc.perform(get("/api/rfis/" + id + "/history").with(otherSme())).andExpect(status().isOk());
        mvc.perform(get("/api/rfis/" + id + "/history").with(admin())).andExpect(status().isOk());
        mvc.perform(get("/api/rfis/" + id + "/history").with(legal())).andExpect(status().isOk());
    }

    @Test
    void returnWithoutComment_400() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        ret(id, legal(), null).andExpect(status().isBadRequest());
        ret(id, legal(), "   ").andExpect(status().isBadRequest());
        mvc.perform(get("/api/rfis/" + id).with(sme())).andExpect(jsonPath("$.status").value("LEGAL_REVIEW"));
    }

    @Test
    void returnWithComment_goesToDraft_commentVisibleAndAudited() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        ret(id, legal(), "Fix clause 3").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.lastReturnComment").value("Fix clause 3"));
        mvc.perform(get("/api/rfis/" + id).with(sme())).andExpect(jsonPath("$.lastReturnComment").value("Fix clause 3"));
        AuditLog r = audit.history("RFI", id).stream().filter(a -> a.getAction().equals("RFI_RETURNED")).findFirst().orElseThrow();
        assertThat(r.getDetail()).containsEntry("comment", "Fix clause 3").containsEntry("from", "LEGAL_REVIEW")
                .containsEntry("to", "DRAFT");
        assertThat(events.stream(DomainEvents.RfiReturned.class).filter(e -> e.rfiId().equals(id))).hasSize(1);
    }

    @Test
    void approveCreatesFrozenVersion_andLaterDraftEditDoesNotChangeIt() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "approve", legal()).andExpect(status().isOk());
        String v1 = jdbc.queryForObject("select survey_json::text from rfi_versions where rfi_id=? and version_no=1",
                String.class, id);
        assertThat(json.readTree(v1)).isEqualTo(json.readTree(SURVEY));
        assertThat(jdbc.queryForObject("select approved_by from rfi_versions where rfi_id=?", UUID.class, id)).isNotNull();

        String edited = SURVEY.replace("One", "Edited");
        putSurvey(id, sme(), edited).andExpect(status().isOk());   // reopens to LEGAL_REVIEW
        String still = jdbc.queryForObject("select survey_json::text from rfi_versions where rfi_id=? and version_no=1",
                String.class, id);
        assertThat(still).contains("One").doesNotContain("Edited");

        act(id, "approve", legal()).andExpect(status().isOk());
        assertThat(versions(id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select survey_json::text from rfi_versions where rfi_id=? and version_no=2",
                String.class, id)).contains("Edited");
    }

    @Test
    void concurrentDoubleApprove_yieldsOneVersion() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "submit", sme()).andExpect(status().isOk());
        ExecutorService ex = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<Integer> call = () -> {
            go.await();
            return act(id, "approve", legal()).andReturn().getResponse().getStatus();
        };
        Future<Integer> a = ex.submit(call);
        Future<Integer> b = ex.submit(call);
        go.countDown();
        List<Integer> codes = List.of(a.get(), b.get());
        ex.shutdown();
        assertThat(codes).containsExactlyInAnyOrder(200, 409);
        assertThat(versions(id)).isEqualTo(1);
    }

    @Test
    void publishFromDraft_409() throws Exception {
        UUID id = newRfiWithSurvey();
        act(id, "publish", sme()).andExpect(status().isConflict());
        act(id, "close", sme()).andExpect(status().isConflict());
        act(id, "approve", legal()).andExpect(status().isConflict());
        ret(id, legal(), "x").andExpect(status().isConflict());
        act(id, "submit", sme()).andExpect(status().isOk());
        act(id, "submit", sme()).andExpect(status().isConflict());
    }

    @Test
    void unknownRfi_404_andUnauthenticated_401_andVendor_403() throws Exception {
        act(UUID.randomUUID(), "submit", sme()).andExpect(status().isNotFound());
        mvc.perform(post("/api/rfis/" + UUID.randomUUID() + "/submit")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/rfis")).andExpect(status().isUnauthorized());
        UUID id = newRfiWithSurvey();
        var v = as("sub-wf-vendor", "vendor_role");
        act(id, "submit", v).andExpect(status().isForbidden());
        mvc.perform(get("/api/rfis").with(v)).andExpect(status().isForbidden());
        mvc.perform(get("/api/rfis/" + id).with(v)).andExpect(status().isForbidden());
        mvc.perform(get("/api/rfis/" + id + "/history").with(v)).andExpect(status().isForbidden());
    }

    @Test
    void versions_staffSeeFrozenSurveyJson_vendorForbidden_unauthenticated401_unknown404() throws Exception {
        UUID id = publishedRfi();
        for (var who : List.of(sme(), legal(), admin())) {
            JsonNode v = json.readTree(mvc.perform(get("/api/rfis/" + id + "/versions").with(who))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(v).hasSize(1);
            assertThat(v.get(0).fieldNames()).toIterable()
                    .containsExactlyInAnyOrder("id", "versionNo", "approvedAt", "surveyJson");
            assertThat(v.get(0).get("versionNo").asInt()).isEqualTo(1);
            assertThat(v.get(0).get("surveyJson").asText()).contains("\"elements\"");
        }
        mvc.perform(get("/api/rfis/" + id + "/versions").with(as("sub-wf-vendor", "vendor_role")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/rfis/" + id + "/versions")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/rfis/" + UUID.randomUUID() + "/versions").with(sme())).andExpect(status().isNotFound());
    }

    @Test
    void scopeActiveExcludesClosed_scopeHistoryOnlyClosed() throws Exception {
        UUID open = newRfiWithSurvey();
        UUID closed = publishedRfi();
        act(closed, "close", sme()).andExpect(status().isOk());

        JsonNode active = json.readTree(mvc.perform(get("/api/rfis").param("scope", "active").with(legal()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode history = json.readTree(mvc.perform(get("/api/rfis").param("scope", "history").with(admin()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(ids(active)).contains(open.toString()).doesNotContain(closed.toString());
        assertThat(ids(history)).contains(closed.toString()).doesNotContain(open.toString());
        for (JsonNode n : history) {
            assertThat(n.get("status").asText()).isEqualTo("CLOSED");
        }
        mvc.perform(get("/api/rfis").param("scope", "bogus").with(sme())).andExpect(status().isBadRequest());
    }

    private static List<String> ids(JsonNode arr) {
        List<String> out = new java.util.ArrayList<>();
        arr.forEach(n -> out.add(n.get("id").asText()));
        return out;
    }
}
