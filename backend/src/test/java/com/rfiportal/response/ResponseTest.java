package com.rfiportal.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.rfiportal.rfi.WorkflowTestSupport;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class ResponseTest extends WorkflowTestSupport {

    private static final String ANSWERS = "{\"q1\":\"hello\"}";

    private TestVendor qualified() {
        return newVendor("sub-resp-" + UUID.randomUUID(), "QUALIFIED");
    }

    private ResultActions save(UUID rfiId, RequestPostProcessor who, String answersJson) throws Exception {
        return mvc.perform(put("/api/vendor/rfis/" + rfiId + "/response").with(who)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("answersJson", answersJson))));
    }

    private JsonNode body(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString());
    }

    private int rows(UUID rfiId) {
        return jdbc.queryForObject("select count(*) from rfi_responses where rfi_id = ?", Integer.class, rfiId);
    }

    private int audits(UUID responseId, String action) {
        return jdbc.queryForObject("select count(*) from audit_log where entity_type = 'RFI_RESPONSE' "
                + "and entity_id = ? and action = ?", Integer.class, responseId.toString(), action);
    }

    @Test
    void qualifiedVendor_savesDraft_thenUpdates_keepsOneRow() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();

        JsonNode first = body(save(rfi, v.caller(), ANSWERS).andExpect(status().isOk()));
        assertThat(first.fieldNames()).toIterable()
                .containsExactlyInAnyOrder("id", "rfiId", "versionId", "draftJson", "submittedJson", "status", "submittedAt", "updatedAt",
                        "hasUnsubmittedChanges");
        assertThat(first.get("status").asText()).isEqualTo("DRAFT");
        assertThat(first.get("submittedAt").isNull()).isTrue();
        UUID id = UUID.fromString(first.get("id").asText());
        assertThat(json.readTree(first.get("draftJson").asText())).isEqualTo(json.readTree(ANSWERS));

        JsonNode second = body(save(rfi, v.caller(), "{\"q1\":\"changed\"}").andExpect(status().isOk()));
        assertThat(second.get("id").asText()).isEqualTo(id.toString());
        assertThat(second.get("submittedAt").asText()).isEqualTo(first.get("submittedAt").asText());
        assertThat(second.get("versionId").asText()).isEqualTo(first.get("versionId").asText());
        assertThat(rows(rfi)).isEqualTo(1);

        JsonNode own = body(mvc.perform(get("/api/vendor/rfis/" + rfi + "/response").with(v.caller()))
                .andExpect(status().isOk()));
        assertThat(own.get("draftJson").asText()).contains("changed");
        assertThat(audits(id, "RESPONSE_DRAFT_SAVED")).isEqualTo(1);
        assertThat(audits(id, "RESPONSE_UPDATED")).isEqualTo(1);
    }

    @Test
    void responseIsBoundToApprovedVersion() throws Exception {
        UUID rfi = publishedRfi();
        UUID versionId = jdbc.queryForObject("select id from rfi_versions where rfi_id = ?", UUID.class, rfi);
        // a newer version exists before the first save: the first save must bind to the latest
        UUID newer = UUID.randomUUID();
        jdbc.update("insert into rfi_versions (id, rfi_id, version_no, survey_json, approved_by, approved_at) "
                        + "select ?, rfi_id, version_no + 1, survey_json, approved_by, now() from rfi_versions where id = ?",
                newer, versionId);
        TestVendor v = qualified();
        JsonNode r = body(save(rfi, v.caller(), ANSWERS).andExpect(status().isOk()));
        assertThat(r.get("versionId").asText()).isEqualTo(newer.toString());
        // a still-later version must not move an existing response
        jdbc.update("insert into rfi_versions (id, rfi_id, version_no, survey_json, approved_by, approved_at) "
                        + "select ?, rfi_id, version_no + 1, survey_json, approved_by, now() from rfi_versions where id = ?",
                UUID.randomUUID(), newer);
        JsonNode again = body(save(rfi, v.caller(), "{\"q1\":\"x\"}").andExpect(status().isOk()));
        assertThat(again.get("versionId").asText()).isEqualTo(newer.toString());
    }

    @Test
    void afterClose_409() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor answered = qualified();
        TestVendor fresh = qualified();
        save(rfi, answered.caller(), ANSWERS).andExpect(status().isOk());
        act(rfi, "close", sme()).andExpect(status().isOk());
        save(rfi, answered.caller(), "{\"q1\":\"late\"}").andExpect(status().isConflict());
        save(rfi, fresh.caller(), ANSWERS).andExpect(status().isConflict());
        assertThat(rows(rfi)).isEqualTo(1);
        // own response stays readable after close
        mvc.perform(get("/api/vendor/rfis/" + rfi + "/response").with(answered.caller())).andExpect(status().isOk());
    }

    @Test
    void notPublishedOrUnknown_404() throws Exception {
        TestVendor v = qualified();
        UUID draft = newRfiWithSurvey();
        UUID approved = newRfiWithSurvey();
        act(approved, "submit", sme()).andExpect(status().isOk());
        act(approved, "approve", legal()).andExpect(status().isOk());
        for (UUID id : List.of(draft, approved, UUID.randomUUID())) {
            save(id, v.caller(), ANSWERS).andExpect(status().isNotFound());
        }
    }

    @Test
    void unqualifiedVendor_404() throws Exception {
        UUID rfi = publishedRfi();
        for (String st : List.of("REGISTERED", "DOCS_SUBMITTED", "REJECTED", "EXPIRED")) {
            TestVendor v = newVendor("sub-resp-unq-" + st + UUID.randomUUID(), st);
            save(rfi, v.caller(), ANSWERS).andExpect(status().isNotFound());
            mvc.perform(get("/api/vendor/rfis/" + rfi + "/response").with(v.caller())).andExpect(status().isNotFound());
        }
        RequestPostProcessor none = as("sub-resp-none-" + UUID.randomUUID(), "vendor_role");
        save(rfi, none, ANSWERS).andExpect(status().isNotFound());
        mvc.perform(get("/api/vendor/rfis/" + rfi + "/response").with(none)).andExpect(status().isNotFound());
        assertThat(rows(rfi)).isZero();
        // unqualified vendors get 404 (not 409) even for a closed RFI: no existence oracle
        act(rfi, "close", sme()).andExpect(status().isOk());
        save(rfi, newVendor("sub-resp-unq-closed" + UUID.randomUUID(), "REGISTERED").caller(), ANSWERS)
                .andExpect(status().isNotFound());
    }

    @Test
    void vendorCannotReadAnotherVendorsResponse() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor a = qualified();
        TestVendor b = qualified();
        save(rfi, a.caller(), "{\"secret\":\"A-ONLY\"}").andExpect(status().isOk());
        mvc.perform(get("/api/vendor/rfis/" + rfi + "/response").with(b.caller())).andExpect(status().isNotFound());
        String bList = mvc.perform(get("/api/vendor/responses").with(b.caller())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(bList).doesNotContain(rfi.toString()).doesNotContain("A-ONLY");
    }

    @Test
    void vendorResponses_listsOnlyOwn_withRfiStatus() throws Exception {
        UUID r1 = publishedRfi();
        UUID r2 = publishedRfi();
        UUID other = publishedRfi();
        TestVendor a = qualified();
        TestVendor b = qualified();
        save(r1, a.caller(), ANSWERS).andExpect(status().isOk());
        save(r2, a.caller(), ANSWERS).andExpect(status().isOk());
        save(other, b.caller(), ANSWERS).andExpect(status().isOk());
        act(r1, "close", sme()).andExpect(status().isOk());

        JsonNode list = body(mvc.perform(get("/api/vendor/responses").with(a.caller())).andExpect(status().isOk()));
        assertThat(list).hasSize(2);
        assertThat(list.get(0).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("rfiId", "rfiNumber", "title", "rfiStatus", "status", "submittedAt", "updatedAt");
        assertThat(list.get(0).get("status").asText()).isEqualTo("DRAFT");
        List<String> ids = new ArrayList<>();
        list.forEach(n -> ids.add(n.get("rfiId").asText()));
        assertThat(ids).containsExactly(r2.toString(), r1.toString()); // newest first
        assertThat(list.get(0).get("rfiStatus").asText()).isEqualTo("PUBLISHED");
        assertThat(list.get(1).get("rfiStatus").asText()).isEqualTo("CLOSED");

        // any vendor status may list their own; a vendor with no row gets an empty list
        TestVendor unq = newVendor("sub-resp-dash-" + UUID.randomUUID(), "REGISTERED");
        assertThat(body(mvc.perform(get("/api/vendor/responses").with(unq.caller())).andExpect(status().isOk())))
                .isEmpty();
    }

    @Test
    void smeAndLegal_seeAllSubmittedResponses() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor a = qualified();
        TestVendor b = qualified();
        save(rfi, a.caller(), "{\"q1\":\"from-a\"}").andExpect(status().isOk());
        save(rfi, b.caller(), "{\"q1\":\"from-b\"}").andExpect(status().isOk());
        for (TestVendor v : List.of(a, b)) {
            mvc.perform(post("/api/vendor/rfis/" + rfi + "/response/submit").with(v.caller())).andExpect(status().isOk());
        }
        for (RequestPostProcessor who : List.of(sme(), otherSme(), legal(), admin())) {
            JsonNode list = body(mvc.perform(get("/api/rfis/" + rfi + "/responses").with(who))
                    .andExpect(status().isOk()));
            assertThat(list).hasSize(2);
            assertThat(list.get(0).fieldNames()).toIterable().containsExactlyInAnyOrder(
                    "id", "rfiId", "vendorId", "vendorName", "versionId", "submittedJson", "submittedAt", "updatedAt");
            assertThat(list.toString()).contains("from-a", "from-b", "Co sub-resp-");
        }
        mvc.perform(get("/api/rfis/" + UUID.randomUUID() + "/responses").with(sme())).andExpect(status().isNotFound());
    }

    @Test
    void vendorCannotListAllResponses_403_andAnonymous401() throws Exception {
        UUID rfi = publishedRfi();
        mvc.perform(get("/api/rfis/" + rfi + "/responses").with(qualified().caller())).andExpect(status().isForbidden());
        mvc.perform(get("/api/rfis/" + rfi + "/responses")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vendor/responses")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vendor/rfis/" + rfi + "/response")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/vendor/rfis/" + rfi + "/response").contentType(MediaType.APPLICATION_JSON)
                .content("{\"answersJson\":\"{}\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vendor/responses").with(sme())).andExpect(status().isForbidden());
        save(rfi, sme(), ANSWERS).andExpect(status().isForbidden());
    }

    @Test
    void invalidAnswers_400() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        for (String bad : List.of("not json", "[1,2]", "\"str\"", "42", "null", "{\"a\":", "", "{\"a\":1} garbage", "{} {}", "{\"a\":1,\"a\":2}",
                "{\"q1\":\"\\u0000\"}", "{\"a\\u0000b\":1}", "{\"q\":[1,[\"x\\u0000\"]]}",
                "[".repeat(1100) + "]".repeat(1100), "{\"a\":" .repeat(1100) + "1" + "}".repeat(1100))) {
            save(rfi, v.caller(), bad).andExpect(status().isBadRequest());
        }
        mvc.perform(put("/api/vendor/rfis/" + rfi + "/response").with(v.caller())
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        String big = "{\"q1\":\"" + "x".repeat(1_048_576) + "\"}";
        save(rfi, v.caller(), big).andExpect(status().isBadRequest());
        // multi-byte: ~600k two-byte characters is under 1M chars but over 1 MB
        save(rfi, v.caller(), "{\"q1\":\"" + "\u00e9".repeat(600_000) + "\"}").andExpect(status().isBadRequest());
        assertThat(rows(rfi)).isZero();
    }

    @Test
    void concurrentFirstSaves_yieldOneRow() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        int n = 8;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String answers = "{\"q1\":\"t" + i + "\"}";
                Callable<Integer> call = () -> save(rfi, v.caller(), answers).andReturn().getResponse().getStatus();
                results.add(pool.submit(call));
            }
            for (Future<Integer> f : results) {
                assertThat(f.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(rows(rfi)).isEqualTo(1);
        UUID id = jdbc.queryForObject("select id from rfi_responses where rfi_id = ?", UUID.class, rfi);
        assertThat(audits(id, "RESPONSE_DRAFT_SAVED")).isEqualTo(1);
        assertThat(audits(id, "RESPONSE_UPDATED")).isEqualTo(n - 1);
    }

    private ResultActions detail(UUID rfiId, RequestPostProcessor who) throws Exception {
        return mvc.perform(get("/api/vendor/responses/" + rfiId).with(who));
    }

    @Test
    void ownDetail_servesAnsweredFrozenVersion_evenAfterCloseAndNewerVersion() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        JsonNode saved = body(save(rfi, v.caller(), ANSWERS).andExpect(status().isOk()));
        UUID answered = UUID.fromString(saved.get("versionId").asText());
        jdbc.update("insert into rfi_versions (id, rfi_id, version_no, survey_json, approved_by, approved_at) "
                + "select ?, rfi_id, version_no + 1, '{\"elements\":[]}', approved_by, now() from rfi_versions where id = ?",
                UUID.randomUUID(), answered);
        act(rfi, "close", sme()).andExpect(status().isOk());

        JsonNode d = body(detail(rfi, v.caller()).andExpect(status().isOk()));
        assertThat(d.fieldNames()).toIterable().containsExactlyInAnyOrder("rfiId", "rfiNumber", "title", "rfiStatus",
                "closeAt", "versionId", "versionNo", "surveyJson", "answersJson", "status", "submittedAt", "updatedAt");
        assertThat(d.get("rfiStatus").asText()).isEqualTo("CLOSED");
        assertThat(d.get("versionId").asText()).isEqualTo(answered.toString());
        assertThat(d.get("surveyJson").asText()).isEqualTo(
                jdbc.queryForObject("select survey_json from rfi_versions where id = ?", String.class, answered));
        assertThat(json.readTree(d.get("answersJson").asText())).isEqualTo(json.readTree(ANSWERS));
    }

    @Test
    void ownDetail_worksForExpiredAndRejectedVendors() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = qualified();
        save(rfi, v.caller(), ANSWERS).andExpect(status().isOk());
        for (String st : List.of("EXPIRED", "REJECTED")) {
            jdbc.update("update vendors set status = ? where id = ?", st, v.vendorId());
            detail(rfi, v.caller()).andExpect(status().isOk());
        }
    }

    @Test
    void ownDetail_404ForOthersNoneOrUnknown_403Staff_401Anonymous() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor owner = qualified();
        TestVendor other = qualified();
        save(rfi, owner.caller(), ANSWERS).andExpect(status().isOk());
        detail(rfi, other.caller()).andExpect(status().isNotFound());
        detail(UUID.randomUUID(), owner.caller()).andExpect(status().isNotFound());
        detail(rfi, sme()).andExpect(status().isForbidden());
        detail(rfi, legal()).andExpect(status().isForbidden());
        mvc.perform(get("/api/vendor/responses/" + rfi)).andExpect(status().isUnauthorized());
    }
}
