package com.rfiportal.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 400 for any query or urlencoded-form parameter (names and decoded values, so %00 included) that contains U+0000.
 * Request bodies are covered by NulRejectingModule; this closes the @RequestParam path. Multipart bodies are
 * deliberately NOT parsed here: this filter runs before Spring Security, and parsing would spool an unauthenticated
 * upload to disk. Text parts of multipart requests are converted/validated by the controllers (enum conversion
 * rejects NUL), and file bytes are never interpreted as text.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class NulParameterFilter extends OncePerRequestFilter {

    private static final String MALFORMED = "Malformed query string";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String problem = problem(request);
        if (problem != null) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            String path = request.getRequestURI().replace("\\", "\\\\").replace("\"", "\\\"");
            response.getOutputStream().write(("{\"status\":400,\"error\":\"Bad Request\",\"message\":\""
                    + problem + "\",\"path\":\"" + path + "\"}").getBytes(StandardCharsets.UTF_8));
            return;
        }
        chain.doFilter(request, response);
    }

    /** The 400 message, or null when the request is fine. */
    private static String problem(HttpServletRequest request) {
        String query = request.getQueryString();
        String type = request.getContentType() == null ? "" : request.getContentType().toLowerCase(java.util.Locale.ROOT);
        boolean queryMayHaveNul = query != null && (query.indexOf('%') >= 0 || query.indexOf('\0') >= 0);
        boolean form = type.startsWith("application/x-www-form-urlencoded");
        boolean noBody = type.isEmpty();
        if (!form && !noBody) {
            // multipart, JSON, anything else: asking the container for parameters could parse (spool) the body before
            // authentication, so only the raw query string is scanned
            return queryMayHaveNul ? scanRawQuery(query) : null;
        }
        if (!queryMayHaveNul && !form) {
            return null; // nothing that could decode to NUL: skip parsing the parameter map
        }
        try {
            for (Map.Entry<String, String[]> e : request.getParameterMap().entrySet()) {
                if (e.getKey().indexOf('\0') >= 0) {
                    return NulCharacterException.MESSAGE;
                }
                for (String v : e.getValue()) {
                    if (v != null && v.indexOf('\0') >= 0) {
                        return NulCharacterException.MESSAGE;
                    }
                }
            }
        } catch (RuntimeException malformed) {
            return null; // undecodable parameters are left to the framework's own handling
        }
        return null;
    }

    /** Strict percent-decoding of the raw query: U+0000 (raw or %00) and malformed escapes are rejected. */
    static String scanRawQuery(String query) {
        for (int i = 0; i < query.length(); i++) {
            char c = query.charAt(i);
            if (c == '\0') {
                return NulCharacterException.MESSAGE;
            }
            if (c == '%') {
                if (i + 2 >= query.length()) {
                    return MALFORMED;
                }
                int hi = Character.digit(query.charAt(i + 1), 16);
                int lo = Character.digit(query.charAt(i + 2), 16);
                if (hi < 0 || lo < 0) {
                    return MALFORMED;
                }
                if (hi == 0 && lo == 0) {
                    return NulCharacterException.MESSAGE;
                }
                i += 2;
            }
        }
        return null;
    }
}
