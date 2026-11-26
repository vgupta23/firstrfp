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

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (hasNul(request)) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            String path = request.getRequestURI().replace("\\", "\\\\").replace("\"", "\\\"");
            response.getOutputStream().write(("{\"status\":400,\"error\":\"Bad Request\",\"message\":\""
                    + NulCharacterException.MESSAGE + "\",\"path\":\"" + path + "\"}").getBytes(StandardCharsets.UTF_8));
            return;
        }
        chain.doFilter(request, response);
    }

    private static boolean hasNul(HttpServletRequest request) {
        String query = request.getQueryString();
        String type = request.getContentType() == null ? "" : request.getContentType().toLowerCase(java.util.Locale.ROOT);
        boolean queryMayHaveNul = query != null && (query.indexOf('%') >= 0 || query.indexOf('\0') >= 0);
        boolean formBody = type.startsWith("application/x-www-form-urlencoded");
        if (!queryMayHaveNul && !formBody) {
            return false; // nothing that could decode to NUL: skip parsing the parameter map
        }
        try {
            for (Map.Entry<String, String[]> e : request.getParameterMap().entrySet()) {
                if (e.getKey().indexOf('\0') >= 0) {
                    return true;
                }
                for (String v : e.getValue()) {
                    if (v != null && v.indexOf('\0') >= 0) {
                        return true;
                    }
                }
            }
        } catch (RuntimeException malformed) {
            return false; // undecodable parameters are left to the framework's own handling
        }
        return false;
    }
}
