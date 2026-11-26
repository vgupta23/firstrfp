package com.rfiportal.security;

import com.rfiportal.user.UserRepository;
import com.rfiportal.user.UserSyncFilter;
import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.Customizer;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

/** Stateless JWT resource server. Realm roles (realm_access.roles) map to ROLE_ + uppercase authorities. */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    /** Methods and headers the SPA needs; credentials (cookies) are never allowed, requests carry bearer tokens. */
    static final List<String> CORS_METHODS = List.of("GET", "POST", "PUT", "DELETE", "OPTIONS");
    static final List<String> CORS_HEADERS = List.of("Authorization", "Content-Type", "Accept");

    /**
     * Allowed origins: rfi.cors.allowed-origins (comma separated) or, when empty, the origin of rfi.public-base-url.
     */
    @Bean
    CorsConfigurationSource corsConfigurationSource(
            @Value("${rfi.cors.allowed-origins:}") List<String> configured,
            @Value("${rfi.public-base-url}") String publicBaseUrl) {
        List<String> origins = configured.stream().map(String::strip).filter(o -> !o.isEmpty()).toList();
        if (origins.isEmpty()) {
            origins = List.of(originOf(publicBaseUrl));
        }
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(origins);
        cors.setAllowedMethods(CORS_METHODS);
        cors.setAllowedHeaders(CORS_HEADERS);
        cors.setAllowCredentials(false);
        cors.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }

    static String originOf(String url) {
        URI uri = URI.create(url.strip());
        if (uri.getScheme() == null || uri.getHost() == null) {
            throw new IllegalStateException("rfi.public-base-url must be an absolute URL: " + url);
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean defaultPort = port < 0 || (port == 443 && scheme.equals("https")) || (port == 80 && scheme.equals("http"));
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + (defaultPort ? "" : ":" + port);
    }

    /**
     * Default issuer + timestamp checks plus: the token must have been issued to one of the allowed clients (azp).
     * This keeps tokens of other clients (admin-cli direct grants, service accounts) out of the API even if a realm
     * misconfiguration lets them be minted without the browser flow's OTP.
     */
    static OAuth2TokenValidator<Jwt> tokenValidator(String issuer, Set<String> allowedAzp) {
        OAuth2TokenValidator<Jwt> azp = jwt -> {
            String actual = jwt.getClaimAsString("azp");
            if (actual != null && allowedAzp.contains(actual)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "The token was not issued to an allowed client", null));
        };
        return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer), azp);
    }

    /** Short timeouts for key/discovery fetches: a hung identity provider must not pin request threads. */
    static RestTemplate restOperations() {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(2000);
        f.setReadTimeout(5000);
        return new RestTemplate(f);
    }

    /**
     * Token decoder. Two modes, both pinned to RS256 and both validating iss (the EXTERNAL issuer, as the browser sees
     * it), timestamps and azp:
     * <ul>
     * <li>rfi.security.jwk-set-uri set (containers: the browser reaches Keycloak at http://localhost:8180 but the
     * backend at http://keycloak:8080): signing keys are fetched from that URI, no discovery.</li>
     * <li>not set: OIDC discovery at the issuer URL, performed lazily on the first token.</li>
     * </ul>
     * Either way the identity provider need not be up at startup.
     */
    @Bean
    static JwtDecoder jwtDecoder(@Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
            @Value("${rfi.security.jwk-set-uri:}") String jwkSetUri,
            @Value("${rfi.security.allowed-azp:rfi-portal-spa}") List<String> allowedAzp) {
        OAuth2TokenValidator<Jwt> validator = tokenValidator(issuer, Set.copyOf(allowedAzp));
        if (jwkSetUri != null && !jwkSetUri.isBlank()) {
            NimbusJwtDecoder d = NimbusJwtDecoder.withJwkSetUri(jwkSetUri.strip())
                    .jwsAlgorithm(SignatureAlgorithm.RS256).restOperations(restOperations()).build();
            d.setJwtValidator(validator);
            return d;
        }
        AtomicReference<NimbusJwtDecoder> delegate = new AtomicReference<>();
        return token -> {
            NimbusJwtDecoder d = delegate.get();
            if (d == null) {
                NimbusJwtDecoder built;
                try {
                    built = NimbusJwtDecoder.withIssuerLocation(issuer).jwsAlgorithm(SignatureAlgorithm.RS256)
                            .restOperations(restOperations()).build();
                } catch (RuntimeException e) {
                    throw new JwtException("The identity provider is unavailable", e);
                }
                built.setJwtValidator(validator);
                delegate.compareAndSet(null, built);
                d = delegate.get();
            }
            return d.decode(token);
        };
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, UserRepository users) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults()) // uses the CorsConfigurationSource bean
                .headers(h -> h
                        .contentSecurityPolicy(c -> c.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .contentTypeOptions(Customizer.withDefaults())
                        .frameOptions(f -> f.deny())
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.NO_REFERRER))
                        // HSTS is written by Spring only for secure requests (behind a proxy: enable forwarded headers)
                        .httpStrictTransportSecurity(s -> s.maxAgeInSeconds(31536000).includeSubDomains(true))
                        // Spring's default cache control (no-cache, no-store, ...) applies unless a controller set its own
                        .cacheControl(Customizer.withDefaults())
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                                "geolocation=(), microphone=(), camera=()")))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/public/vendor-registration").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN_ROLE")
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(jwtConverter())))
                .addFilterAfter(new UserSyncFilter(users), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    static Converter<Jwt, AbstractAuthenticationToken> jwtConverter() {
        return jwt -> {
            Collection<GrantedAuthority> authorities = CurrentUser.realmRoles(jwt).stream()
                    .<GrantedAuthority>map(r -> new SimpleGrantedAuthority("ROLE_" + r.toUpperCase(Locale.ROOT)))
                    .toList();
            return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
        };
    }
}
