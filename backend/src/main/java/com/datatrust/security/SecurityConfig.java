package com.datatrust.security;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * OAuth2 resource server. {@code AUTH_MODE=dev}: HS256 tokens signed with {@code JWT_DEV_SECRET};
 * {@code AUTH_MODE=entra}: Entra ID issuer/JWKS for {@code ENTRA_TENANT_ID}, audience {@code ENTRA_API_AUDIENCE}.
 * Roles come from the {@code roles} claim in both modes and become {@code ROLE_<name>} authorities.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@org.springframework.boot.context.properties.EnableConfigurationProperties(AuthProperties.class)
public class SecurityConfig {

    private static final String[] PUBLIC = {
        "/actuator/health", "/actuator/health/**", "/actuator/info",
        "/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**",
        "/api/v1/auth/dev-personas", "/api/v1/auth/dev-token", "/error"
    };

    @Bean
    public SecurityFilterChain apiSecurity(HttpSecurity http, JwtAuthenticationConverter converter) throws Exception {
        AuthenticationEntryPoint entryPoint = (req, res, ex) ->
                problem(res, 401, "Unauthorized", "A valid bearer token is required.");
        AccessDeniedHandler denied = (req, res, ex) ->
                problem(res, 403, "Forbidden", "You do not have permission for this action.");
        http.csrf(c -> c.disable())
                .cors(c -> { })
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(PUBLIC).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o
                        .jwt(j -> j.jwtAuthenticationConverter(converter))
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(denied))
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint).accessDeniedHandler(denied));
        return http.build();
    }

    static void problem(HttpServletResponse res, int status, String title, String detail) throws IOException {
        res.setStatus(status);
        res.setContentType("application/problem+json");
        res.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status
                + ",\"detail\":\"" + detail + "\"}");
    }

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("roles");
        roles.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(roles);
        return converter;
    }

    @Bean
    public JwtDecoder jwtDecoder(AuthProperties props) {
        if (props.dev()) {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(DevTokenService.secretKey(props.devSecret()))
                    .macAlgorithm(MacAlgorithm.HS256).build();
            decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(DevTokenService.ISSUER));
            return decoder;
        }
        String tenant = props.entraTenantId();
        if (tenant == null || tenant.isBlank()) {
            throw new IllegalStateException("AUTH_MODE=entra requires ENTRA_TENANT_ID");
        }
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withJwkSetUri("https://login.microsoftonline.com/" + tenant + "/discovery/v2.0/keys").build();
        decoder.setJwtValidator(entraValidator(tenant, props.entraApiAudience()));
        return decoder;
    }

    static OAuth2TokenValidator<Jwt> entraValidator(String tenant, String audience) {
        Set<String> issuers = Set.of("https://login.microsoftonline.com/" + tenant + "/v2.0",
                "https://sts.windows.net/" + tenant + "/");
        List<String> audiences = audience == null ? List.of()
                : Arrays.stream(audience.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        OAuth2TokenValidator<Jwt> iss = new JwtClaimValidator<Object>("iss", v -> v != null && issuers.contains(v.toString()));
        OAuth2TokenValidator<Jwt> aud = new JwtClaimValidator<Object>("aud", v -> {
            if (audiences.isEmpty()) {
                return false;
            }
            if (v instanceof Collection<?> c) {
                return c.stream().anyMatch(a -> audiences.contains(String.valueOf(a)));
            }
            return v != null && audiences.contains(v.toString());
        });
        return new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(), iss, aud);
    }

    @Bean
    @ConditionalOnProperty(name = "dt.auth.mode", havingValue = "dev", matchIfMissing = true)
    public DevTokenService devTokenService(AuthProperties props, Clock clock) {
        return new DevTokenService(props, clock);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(AuthProperties props) {
        CorsConfiguration cfg = new CorsConfiguration();
        List<String> origins = props.corsOrigins() == null || props.corsOrigins().isEmpty()
                ? List.of("http://localhost:4200") : props.corsOrigins();
        cfg.setAllowedOrigins(origins);
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "X-Requested-With"));
        cfg.setExposedHeaders(List.of("Location"));
        cfg.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }
}
