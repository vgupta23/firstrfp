package com.rfiportal.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rfiportal.rfi.WorkflowTestSupport;
import com.rfiportal.security.RateLimiter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** U+0000 in any request text is a curated 400 (never a 500 from Postgres) and nothing is stored or audited. */
class NulRejectionTest extends WorkflowTestSupport {

    private static final String MSG = "Text must not contain NUL characters";
    private static final String NUL = "a\u0000b";

    @Autowired RateLimiter registrationLimiter;

    private ResultActions postJson(String url, RequestPostProcessor who, Map<String, Object> body) throws Exception {
        return mvc.perform(post(url).with(who).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    private static Map<String, Object> with(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private void expectCurated400(ResultActions r) throws Exception {
        r.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(MSG))
                .andExpect(jsonPath("$.status").value(400));
    }

    private long auditRows() { return jdbc.queryForObject("select count(*) from audit_log", Long.class); }

    @Test
    void clarificationFields_allFour() throws Exception {
        UUID rfi = publishedRfi();
        TestVendor v = newVendor("sub-nul-" + UUID.randomUUID(), "QUALIFIED");
        long audits = auditRows();
        expectCurated400(postJson("/api/vendor/rfis/" + rfi + "/clarifications", v.caller(), with("question", NUL)));
        assertThat(jdbc.queryForObject("select count(*) from clarifications where rfi_id = ?", Integer.class, rfi)).isZero();

        postJson("/api/vendor/rfis/" + rfi + "/clarifications", v.caller(), with("question", "fine"))
                .andExpect(status().isCreated());
        UUID c = UUID.fromString(jdbc.queryForObject("select id::text from clarifications where rfi_id = ?",
                String.class, rfi));
        expectCurated400(postJson("/api/clarifications/" + c + "/answer", sme(),
                with("publicQuestionText", NUL, "answerText", "ok")));
        expectCurated400(postJson("/api/clarifications/" + c + "/answer", sme(),
                with("publicQuestionText", "ok", "answerText", NUL)));
        assertThat(jdbc.queryForObject("select status from clarifications where id = ?", String.class, c))
                .isEqualTo("OPEN");
        postJson("/api/clarifications/" + c + "/answer", sme(), with("publicQuestionText", "p", "answerText", "a"))
                .andExpect(status().isOk());
        long afterGood = auditRows();
        expectCurated400(postJson("/api/clarifications/" + c + "/unpublish", legal(), with("reason", NUL)));
        assertThat(auditRows()).isEqualTo(afterGood);
        assertThat(jdbc.queryForObject("select status from clarifications where id = ?", String.class, c))
                .isEqualTo("ANSWERED");
        assertThat(afterGood).isGreaterThan(audits);
    }

    @Test
    void addendumFields() throws Exception {
        UUID rfi = publishedRfi();
        long audits = auditRows();
        expectCurated400(postJson("/api/rfis/" + rfi + "/addenda", sme(), with("title", NUL, "body", "b")));
        expectCurated400(postJson("/api/rfis/" + rfi + "/addenda", sme(), with("title", "t", "body", NUL)));
        assertThat(jdbc.queryForObject("select count(*) from addenda where rfi_id = ?", Integer.class, rfi)).isZero();
        expectCurated400(postJson("/api/addenda/" + UUID.randomUUID() + "/return", legal(), with("comment", NUL)));
        assertThat(auditRows()).isEqualTo(audits);
    }

    @Test
    void rfiCreateFields() throws Exception {
        long audits = auditRows();
        String closeAt = java.time.Instant.now().plus(java.time.Duration.ofDays(5)).toString();
        expectCurated400(postJson("/api/rfis", sme(), with("title", NUL, "description", "d", "closeAt", closeAt)));
        expectCurated400(postJson("/api/rfis", sme(), with("title", "t", "description", NUL, "closeAt", closeAt)));
        assertThat(auditRows()).isEqualTo(audits);
    }

    @Test
    void vendorRegistrationLegalName() throws Exception {
        registrationLimiter.reset();
        // the registration endpoint deliberately answers every unreadable body with the same generic 400
        mvc.perform(post("/api/public/vendor-registration").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(with("legalName", NUL))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("malformed_request"));
        assertThat(jdbc.queryForObject("select count(*) from vendors where company_name like ?", Integer.class,
                "a%b")).isZero();
        registrationLimiter.reset();
    }

    @Test
    void adminCreateUserNames() throws Exception {
        long audits = auditRows();
        for (String field : new String[] {"firstName", "lastName", "email"}) {
            Map<String, Object> body = with("email", "x@example.com", "firstName", "F", "lastName", "L",
                    "role", "legal_role");
            body.put(field, NUL);
            expectCurated400(postJson("/api/admin/users", admin(), body));
        }
        assertThat(auditRows()).isEqualTo(audits);
    }

    @Test
    void queryParameters_rawAndEncoded() throws Exception {
        expectCurated400(mvc.perform(get(java.net.URI.create("/api/bank?q=a%00b")).with(legal())));
        expectCurated400(mvc.perform(get(java.net.URI.create("/api/bank?category=a%00b")).with(legal())));
        // form-encoded text parameters (the other way a @RequestParam can arrive) are checked too
        expectCurated400(mvc.perform(post("/api/bank").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("category", NUL).with(legal())));
        mvc.perform(get("/api/bank?q=fine").with(legal())).andExpect(status().isOk());
    }

    @Test
    void otherUnreadableBodies_stayPlain400_withoutDetail() throws Exception {
        mvc.perform(post("/api/rfis").with(sme()).contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(""));
    }
}
