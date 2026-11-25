package com.rfiportal.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Limits the public vendor registration endpoint per client IP. It is an MVC interceptor registered with the same path
 * pattern as the controller (see WebConfig), so whatever URL variant Spring routes to the controller is counted; a
 * servlet filter comparing raw URIs could be bypassed with encoded paths. The IP is request.getRemoteAddr(): behind a
 * reverse proxy configure server.forward-headers-strategy; X-Forwarded-For is never read here directly.
 */
@Component
public class RateLimitInterceptor implements HandlerInterceptor {

    private final SlidingWindowRateLimiter limiter;

    public RateLimitInterceptor(SlidingWindowRateLimiter limiter) {
        this.limiter = limiter;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (!HttpMethod.POST.matches(request.getMethod()) || limiter.tryAcquire(request.getRemoteAddr())) {
            return true;
        }
        response.setStatus(429);
        response.setHeader("Retry-After", String.valueOf(limiter.window().toSeconds()));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"error\":\"too_many_requests\"}");
        return false;
    }
}
