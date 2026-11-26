package com.rfiportal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rfiportal.rfi.WorkflowTestSupport;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

/** Security headers, CORS allow-list and the append-only audit log. */
class HardeningTest extends WorkflowTestSupport {

    private static final String ALLOWED = "http://localhost:5173";
    private static final String FOREIGN = "https://evil.example.com";

    // ---- headers

    @Test
    void responsesCarrySecurityHeaders() throws Exception {
        MvcResult res = mvc.perform(get("/api/me").with(sme())).andExpect(status().isOk()).andReturn();
        var r = res.getResponse();
        assertThat(r.getHeader("Content-Security-Policy")).isEqualTo("default-src 'none'; frame-ancestors 'none'");
        assertThat(r.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(r.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(r.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(r.getHeader("Permissions-Policy")).isEqualTo("geolocation=(), microphone=(), camera=()");
        assertThat(r.getHeader("Cache-Control")).contains("no-store");
        assertThat(r.getHeader("Strict-Transport-Security")).as("plain http request").isNull();
    }

    @Test
    void errorAndUnauthenticatedResponsesCarryHeadersToo() throws Exception {
        var r = mvc.perform(get("/api/me")).andExpect(status().isUnauthorized()).andReturn().getResponse();
        assertThat(r.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(r.getHeader("Content-Security-Policy")).contains("default-src 'none'");
        assertThat(r.getHeader("Cache-Control")).contains("no-store");
    }

    @Test
    void hstsOnlyOnSecureRequests() throws Exception {
        mvc.perform(get("/api/me").with(sme()).secure(true))
                .andExpect(header().string("Strict-Transport-Security", "max-age=31536000 ; includeSubDomains"));
        mvc.perform(get("/api/me").with(sme()).header("X-Forwarded-Proto", "https").secure(false))
                .andExpect(header().doesNotExist("Strict-Transport-Security")); // forwarded headers are the proxy's job
    }

    // ---- CORS

    @Test
    void corsAllowsConfiguredOriginWithoutCredentials() throws Exception {
        var pre = mvc.perform(options("/api/me").header("Origin", ALLOWED)
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization,content-type"))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(pre.getHeader("Access-Control-Allow-Origin")).isEqualTo(ALLOWED);
        assertThat(pre.getHeader("Access-Control-Allow-Credentials")).isNull();
        assertThat(pre.getHeader("Access-Control-Max-Age")).isEqualTo("3600");
        assertThat(pre.getHeader("Access-Control-Allow-Methods")).contains("GET", "POST", "PUT", "DELETE", "OPTIONS");

        var simple = mvc.perform(get("/api/me").with(sme()).header("Origin", ALLOWED))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(simple.getHeader("Access-Control-Allow-Origin")).isEqualTo(ALLOWED);
    }

    @Test
    void corsRejectsForeignOrigin() throws Exception {
        var pre = mvc.perform(options("/api/me").header("Origin", FOREIGN)
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization"))
                .andReturn().getResponse();
        assertThat(pre.getStatus()).isEqualTo(403);
        assertThat(pre.getHeader("Access-Control-Allow-Origin")).isNull();

        var simple = mvc.perform(get("/api/me").with(sme()).header("Origin", FOREIGN)).andReturn().getResponse();
        assertThat(simple.getHeader("Access-Control-Allow-Origin")).isNull();
        assertThat(simple.getStatus()).isEqualTo(403);
    }

    @Test
    void corsRejectsDisallowedHeadersAndMethods() throws Exception {
        var r = mvc.perform(options("/api/me").header("Origin", ALLOWED)
                        .header("Access-Control-Request-Method", "PATCH"))
                .andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(403);
        assertThat(r.getHeader("Access-Control-Allow-Origin")).isNull();
    }

    // ---- multipart is authenticated before anything is parsed

    @Test
    void unauthenticatedMultipartIsRejected401() throws Exception {
        mvc.perform(multipart("/api/vendor/documents")
                        .file(new MockMultipartFile("file", "a.pdf", "application/pdf", new byte[] {1, 2, 3}))
                        .param("type", "NDA"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void multipartWithEncodedQuery_isStill401_andNulInQueryIs400() throws Exception {
        var file = new MockMultipartFile("file", "a.pdf", "application/pdf", new byte[] {1});
        // the raw query string is set after the builder (the URI template would re-encode the '%')
        mvc.perform(multipart("/api/vendor/documents").file(file).param("type", "NDA")
                        .with(r -> { r.setQueryString("a=%41"); return r; }))
                .andExpect(status().isUnauthorized());
        mvc.perform(multipart("/api/vendor/documents").file(file).param("type", "NDA")
                        .with(r -> { r.setQueryString("a=%00"); return r; }))
                .andExpect(status().isBadRequest());
    }

    // ---- append-only audit log

    private UUID insertAudit() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into audit_log (id, action, entity_type, entity_id) values (?, 'HARDENING_TEST', 'TEST', ?)",
                id, id.toString());
        return id;
    }

    @Test
    void auditInsertStillWorks() {
        UUID id = insertAudit();
        assertThat(jdbc.queryForObject("select count(*) from audit_log where id = ?", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void auditUpdateOrDeleteOrTruncate_throws() {
        UUID id = insertAudit();
        assertThatThrownBy(() -> jdbc.update("update audit_log set action = 'X' where id = ?", id))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("audit_log is append-only");
        assertThatThrownBy(() -> jdbc.update("delete from audit_log where id = ?", id))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("audit_log is append-only");
        assertThatThrownBy(() -> jdbc.execute("truncate table audit_log"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("audit_log is append-only");
        assertThat(jdbc.queryForObject("select action from audit_log where id = ?", String.class, id))
                .isEqualTo("HARDENING_TEST");
    }
}
