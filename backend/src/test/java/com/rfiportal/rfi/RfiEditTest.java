package com.rfiportal.rfi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rfiportal.AbstractIntegrationTest;
import com.rfiportal.audit.AuditService;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class RfiEditTest extends AbstractIntegrationTest {

    @Autowired ObjectMapper json;
    @Autowired RfiRepository rfis;
    @Autowired AuditService audit;

    private RequestPostProcessor as(String sub, String role) {
        return jwt().jwt(j -> j.subject(sub)
                        .claim("email", sub + "@example.com")
                        .claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(Locale.ROOT)));
    }

    private RequestPostProcessor sme() { return as("sub-edit-sme", "sme_role"); }
    private RequestPostProcessor otherSme() { return as("sub-edit-sme2", "sme_role"); }
    private RequestPostProcessor legal() { return as("sub-edit-legal", "legal_role"); }

    private static String q(String name) {
        return "{\"type\":\"text\",\"name\":\"" + name + "\",\"title\":\"T " + name + "\"}";
    }

    private static String survey(String... names) {
        StringBuilder sb = new StringBuilder("{\"pages\":[{\"name\":\"page1\",\"elements\":[");
        for (int i = 0; i < names.length; i++) {
            sb.append(i > 0 ? "," : "").append(q(names[i]));
        }
        return sb.append("]}]}").toString();
    }

    private UUID newRfi() throws Exception {
        String res = mvc.perform(post("/api/rfis").with(sme()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Edit me\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(res).get("id").asText());
    }

    private void setStatus(UUID id, RfiStatus s) {
        Rfi r = rfis.findById(id).orElseThrow();
        r.changeStatus(s);
        rfis.save(r);
    }

    private org.springframework.test.web.servlet.ResultActions putSurvey(UUID id, RequestPostProcessor who, String surveyJson)
            throws Exception {
        return mvc.perform(put("/api/rfis/" + id + "/survey").with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("surveyJson", surveyJson))));
    }

    private org.springframework.test.web.servlet.ResultActions addQs(UUID id, RequestPostProcessor who, List<?> ids)
            throws Exception {
        return mvc.perform(post("/api/rfis/" + id + "/questions").with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("bankItemIds", ids))));
    }

    private String bankItem(String name) throws Exception {
        String res = mvc.perform(post("/api/bank").with(legal()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("category", "c", "tags", List.of(), "questionJson", q(name)))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asText();
    }

    private JsonNode stored(UUID id) throws Exception {
        return json.readTree(rfis.findById(id).orElseThrow().getSurveyJson());
    }

    @Test
    void surveyWithTrailingGarbageOrDuplicateKeys_400() throws Exception {
        UUID id = newRfi();
        for (String bad : List.of(survey("a1") + " garbage", "{} {}", "{\"pages\":[],\"pages\":[]}",
                "{\"title\":\"a\\u0000b\"}")) {
            putSurvey(id, sme(), bad).andExpect(status().isBadRequest());
        }
    }

    @Test
    void smeEditsOwnDraft_ok() throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), survey("a1")).andExpect(status().isOk());
        assertThat(stored(id).at("/pages/0/elements/0/name").asText()).isEqualTo("a1");
        assertThat(audit.history("RFI", id)).extracting("action").contains("RFI_SURVEY_UPDATED");
    }

    @Test
    void smeEditsOthersDraft_403() throws Exception {
        UUID id = newRfi();
        putSurvey(id, otherSme(), survey("a1")).andExpect(status().isForbidden());
    }

    @Test
    void smeEditsOwnRfiInLegalReview_409() throws Exception {
        UUID id = newRfi();
        setStatus(id, RfiStatus.LEGAL_REVIEW);
        putSurvey(id, sme(), survey("a1")).andExpect(status().isConflict());
    }

    @Test
    void legalEditsInLegalReview_ok() throws Exception {
        UUID id = newRfi();
        setStatus(id, RfiStatus.LEGAL_REVIEW);
        putSurvey(id, legal(), survey("a1")).andExpect(status().isOk());
        assertThat(rfis.findById(id).orElseThrow().getStatus()).isEqualTo(RfiStatus.LEGAL_REVIEW);
    }

    @Test
    void editApproved_movesBackToLegalReview() throws Exception {
        UUID id = newRfi();
        setStatus(id, RfiStatus.APPROVED);
        putSurvey(id, sme(), survey("a1")).andExpect(status().isOk());
        assertThat(rfis.findById(id).orElseThrow().getStatus()).isEqualTo(RfiStatus.LEGAL_REVIEW);
        assertThat(audit.history("RFI", id)).extracting("action").contains("RFI_REOPENED_TO_LEGAL_REVIEW");

        UUID id2 = newRfi();
        setStatus(id2, RfiStatus.APPROVED);
        putSurvey(id2, legal(), survey("a1")).andExpect(status().isOk());
        assertThat(rfis.findById(id2).orElseThrow().getStatus()).isEqualTo(RfiStatus.LEGAL_REVIEW);
    }

    @Test
    void editPublished_409() throws Exception {
        UUID id = newRfi();
        setStatus(id, RfiStatus.PUBLISHED);
        putSurvey(id, legal(), survey("a1")).andExpect(status().isConflict());
        setStatus(id, RfiStatus.CLOSED);
        putSurvey(id, legal(), survey("a1")).andExpect(status().isConflict());
        addQs(id, legal(), List.of(UUID.randomUUID())).andExpect(status().isConflict());
    }

    @Test
    void addBankQuestions_copiesIntoSurvey_andLaterBankEditDoesNotChangeRfi() throws Exception {
        UUID id = newRfi();
        String b1 = bankItem("bq1");
        String b2 = bankItem("bq2");
        addQs(id, sme(), List.of(b1)).andExpect(status().isOk());
        addQs(id, sme(), List.of(b2)).andExpect(status().isOk());
        JsonNode s = stored(id);
        assertThat(s.at("/pages/0/name").asText()).isEqualTo("page1");
        assertThat(s.at("/pages/0/elements")).hasSize(2);
        assertThat(s.at("/pages/0/elements/0/title").asText()).isEqualTo("T bq1");
        assertThat(audit.history("RFI", id)).extracting("action").contains("RFI_QUESTIONS_ADDED");

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/bank/" + b1).with(legal()))
                .andExpect(status().isNoContent());
        mvc.perform(put("/api/bank/" + b1).with(legal()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("category", "c", "tags", List.of(),
                                "questionJson", "{\"type\":\"text\",\"name\":\"bq1\",\"title\":\"CHANGED\"}"))))
                .andExpect(status().isNotFound());
        assertThat(stored(id).at("/pages/0/elements/0/title").asText()).isEqualTo("T bq1");
        assertThat(rfis.findById(id).orElseThrow().getSurveyJson()).doesNotContain(b1).doesNotContain("CHANGED");
    }

    @Test
    void addBankQuestions_appendsToLastPage() throws Exception {
        UUID id = newRfi();
        String two = "{\"pages\":[{\"name\":\"p1\",\"elements\":[" + q("x1") + "]},{\"name\":\"p2\",\"elements\":[]}]}";
        putSurvey(id, sme(), two).andExpect(status().isOk());
        addQs(id, sme(), List.of(bankItem("bq3"))).andExpect(status().isOk());
        assertThat(stored(id).at("/pages/0/elements")).hasSize(1);
        assertThat(stored(id).at("/pages/1/elements/0/name").asText()).isEqualTo("bq3");
    }

    @Test
    void addBankQuestions_duplicateName_400() throws Exception {
        UUID id = newRfi();
        String b = bankItem("dup1");
        addQs(id, sme(), List.of(b)).andExpect(status().isOk());
        addQs(id, sme(), List.of(b)).andExpect(status().isBadRequest());
        assertThat(stored(id).at("/pages/0/elements")).hasSize(1);
    }

    @Test
    void updateSurvey_duplicateName_400() throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), survey("same", "same")).andExpect(status().isBadRequest());
    }

    @Test
    void updateSurvey_invalidJson_400() throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), "{not json").andExpect(status().isBadRequest());
        putSurvey(id, sme(), "[1,2]").andExpect(status().isBadRequest());
    }

    @Test
    void updateSurvey_over1MB_400() throws Exception {
        UUID id = newRfi();
        String big = "{\"pages\":[],\"pad\":\"" + "x".repeat(1_048_576) + "\"}";
        putSurvey(id, sme(), big).andExpect(status().isBadRequest());
    }

    @Test
    void vendor_403() throws Exception {
        UUID id = newRfi();
        RequestPostProcessor v = as("sub-edit-vendor", "vendor_role");
        putSurvey(id, v, survey("a1")).andExpect(status().isForbidden());
        addQs(id, v, List.of(UUID.randomUUID())).andExpect(status().isForbidden());
        mvc.perform(post("/api/rfis/" + id + "/promote-question").with(v).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionName\":\"a1\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void unauthenticated_401() throws Exception {
        mvc.perform(put("/api/rfis/" + UUID.randomUUID() + "/survey").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"surveyJson\":\"{}\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownRfi_404() throws Exception {
        putSurvey(UUID.randomUUID(), sme(), survey("a1")).andExpect(status().isNotFound());
        addQs(UUID.randomUUID(), sme(), List.of(UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test
    void unknownAndInactiveBankItem_404() throws Exception {
        UUID id = newRfi();
        addQs(id, sme(), List.of(UUID.randomUUID())).andExpect(status().isNotFound());
        String b = bankItem("gone1");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/bank/" + b).with(legal()))
                .andExpect(status().isNoContent());
        addQs(id, sme(), List.of(b)).andExpect(status().isNotFound());
        assertThat(stored(id).has("pages")).isFalse();
    }

    @Test
    void promoteQuestion_copiesToBank() throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), survey("p1", "p2")).andExpect(status().isOk());
        String res = mvc.perform(post("/api/rfis/" + id + "/promote-question").with(sme())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionName\":\"p2\",\"category\":\"promo\",\"tags\":[\"t\"]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode n = json.readTree(res);
        assertThat(n.get("category").asText()).isEqualTo("promo");
        assertThat(json.readTree(n.get("questionJson").asText()).get("name").asText()).isEqualTo("p2");
        assertThat(audit.history("RFI", id)).extracting("action").contains("RFI_QUESTION_PROMOTED");

        mvc.perform(post("/api/rfis/" + id + "/promote-question").with(sme())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"questionName\":\"nope\"}"))
                .andExpect(status().isNotFound());
    }

    private static final String ROOT = "{\"elements\":[" + q("r1") + "," + q("r2") + "]}";

    @Test
    void rootElements_duplicateName_400() throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), "{\"elements\":[" + q("d") + "," + q("d") + "]}").andExpect(status().isBadRequest());
        putSurvey(id, sme(), "{\"pages\":[{\"name\":\"p\",\"elements\":[" + q("d") + "]}],\"elements\":[" + q("d") + "]}")
                .andExpect(status().isBadRequest());
        putSurvey(id, sme(), "{\"elements\":[{\"type\":\"paneldynamic\",\"name\":\"pd\",\"templateElements\":["
                + q("d") + "]}," + q("d") + "]}").andExpect(status().isBadRequest());
    }

    @Test
    void addBankQuestion_toRootElementsSurvey_appendsThere() throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), ROOT).andExpect(status().isOk());
        addQs(id, sme(), List.of(bankItem("r3"))).andExpect(status().isOk());
        JsonNode s = stored(id);
        assertThat(s.has("pages")).isFalse();
        assertThat(s.get("elements")).hasSize(3);
        assertThat(s.at("/elements/2/name").asText()).isEqualTo("r3");
        addQs(id, sme(), List.of(bankItem("r1"))).andExpect(status().isBadRequest());
    }

    @Test
    void promote_findsRootLevelQuestion() throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), ROOT).andExpect(status().isOk());
        mvc.perform(post("/api/rfis/" + id + "/promote-question").with(sme()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionName\":\"r2\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void promote_permissions() throws Exception {
        UUID id = newRfi();
        putSurvey(id, sme(), survey("pp")).andExpect(status().isOk());
        String body = "{\"questionName\":\"pp\"}";
        mvc.perform(post("/api/rfis/" + id + "/promote-question").with(otherSme()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/rfis/" + id + "/promote-question").with(as("sub-edit-admin", "admin_role"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/rfis/" + id + "/promote-question").with(sme()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/rfis/" + id + "/promote-question").with(legal()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
    }
}
