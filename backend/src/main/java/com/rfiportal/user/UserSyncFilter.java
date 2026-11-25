package com.rfiportal.user;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/** Upserts the local UserAccount for an authenticated JWT and exposes its id as a request attribute. */
public class UserSyncFilter extends OncePerRequestFilter {

    public static final String USER_ID_ATTRIBUTE = UserSyncFilter.class.getName() + ".USER_ID";

    private final UserRepository users;

    public UserSyncFilter(UserRepository users) {
        this.users = users;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken token && auth.isAuthenticated()) {
            request.setAttribute(USER_ID_ATTRIBUTE, sync(token.getToken()));
        }
        chain.doFilter(request, response);
    }

    private UUID sync(Jwt jwt) {
        String sub = jwt.getSubject();
        String email = jwt.getClaimAsString("email");
        UserAccount user = users.findByKeycloakSub(sub).orElse(null);
        if (user == null) {
            try {
                user = users.saveAndFlush(new UserAccount(UUID.randomUUID(), sub, email));
            } catch (DataIntegrityViolationException race) {
                user = users.findByKeycloakSub(sub).orElseThrow(() -> race);
            }
        } else if (!Objects.equals(user.getEmail(), email)) {
            user.setEmail(email);
            users.save(user);
        }
        return user.getId();
    }
}
