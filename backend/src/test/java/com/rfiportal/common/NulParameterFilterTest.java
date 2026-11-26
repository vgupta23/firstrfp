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
        final AtomicInteger partReads = new AtomicInteger();

        @Override
        public java.util.Collection<jakarta.servlet.http.Part> getParts() throws java.io.IOException, jakarta.servlet.ServletException {
            partReads.incrementAndGet();
            return super.getParts();
        }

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

    private MockHttpServletResponse multipart(String query, CountingRequest req) throws Exception {
        req.setMethod("POST");
        req.setRequestURI("/api/x");
        req.setContentType("multipart/form-data; boundary=x");
        req.setQueryString(query);
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new NulParameterFilter().doFilter(req, res, chain);
        assertThat(req.parameterReads.get()).as("getParameterMap").isZero();
        assertThat(req.partReads.get()).as("getParts").isZero();
        if (res.getStatus() == 200) {
            assertThat(chain.getRequest()).isNotNull();
        }
        return res;
    }

    @Test
    void multipartWithEncodedQueryIsPassedOnWithoutParsing() throws Exception {
        assertThat(multipart("a=%41&b=%C3%A9", new CountingRequest()).getStatus()).isEqualTo(200);
    }

    @Test
    void multipartWithNulInQueryIs400_withoutParsing() throws Exception {
        assertThat(multipart("a=%00", new CountingRequest()).getStatus()).isEqualTo(400);
        assertThat(multipart("x%00y=1", new CountingRequest()).getStatus()).isEqualTo(400);
        assertThat(multipart("a=b&c=%2500%00", new CountingRequest()).getStatus()).isEqualTo(400);
    }

    @Test
    void multipartWithMalformedPercentEscapeIs400_withoutThrowing() throws Exception {
        assertThat(multipart("a=%zz", new CountingRequest()).getStatus()).isEqualTo(400);
        assertThat(multipart("a=%4", new CountingRequest()).getStatus()).isEqualTo(400);
    }

    @Test
    void otherNonFormBodiesAreNeverParsedEither() throws Exception {
        CountingRequest req = new CountingRequest();
        req.setMethod("POST");
        req.setRequestURI("/api/x");
        req.setContentType("application/json");
        req.setQueryString("a=%41");
        new NulParameterFilter().doFilter(req, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(req.parameterReads.get()).isZero();
    }
}
