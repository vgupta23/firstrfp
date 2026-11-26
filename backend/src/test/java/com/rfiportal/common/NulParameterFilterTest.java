package com.rfiportal.common;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The filter runs before Spring Security, so it must never parse (spool) a multipart body. */
class NulParameterFilterTest {

    static class CountingRequest extends MockHttpServletRequest {
        final AtomicInteger parameterReads = new AtomicInteger();

        @Override
        public Map<String, String[]> getParameterMap() {
            parameterReads.incrementAndGet();
            return super.getParameterMap();
        }
    }

    private int reads(String method, String contentType, String query) throws Exception {
        CountingRequest req = new CountingRequest();
        req.setMethod(method);
        req.setRequestURI("/api/x");
        req.setContentType(contentType);
        req.setQueryString(query);
        MockFilterChain chain = new MockFilterChain();
        new NulParameterFilter().doFilter((HttpServletRequest) req, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).as("request passed on").isNotNull();
        return req.parameterReads.get();
    }

    @Test
    void multipartBodyIsNeverParsedByTheFilter() throws Exception {
        assertThat(reads("POST", "multipart/form-data; boundary=x", null)).isZero();
    }

    @Test
    void formBodiesAndEncodedQueriesAreStillChecked() throws Exception {
        assertThat(reads("POST", "application/x-www-form-urlencoded", null)).isPositive();
        assertThat(reads("GET", null, "a=%00")).isPositive();
    }

    @Test
    void nulInQueryIsStillRejected() throws Exception {
        CountingRequest req = new CountingRequest();
        req.setMethod("GET");
        req.setRequestURI("/api/x");
        req.setQueryString("a=%00");
        req.addParameter("a", "x\u0000y");
        MockHttpServletResponse res = new MockHttpServletResponse();
        new NulParameterFilter().doFilter(req, res, new MockFilterChain());
        assertThat(res.getStatus()).isEqualTo(400);
    }
}
