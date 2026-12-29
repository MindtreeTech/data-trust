package com.datatrust.security;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code AUTH_MODE=dev}: HS256 dev tokens; {@code AUTH_MODE=entra}: Entra ID tokens. */
@ConfigurationProperties("dt.auth")
public record AuthProperties(String mode, String devSecret, Duration devTokenTtl, String entraTenantId,
        String entraApiAudience, List<String> corsOrigins) {

    public boolean dev() {
        return mode == null || mode.isBlank() || "dev".equalsIgnoreCase(mode);
    }

    public Duration ttl() {
        return devTokenTtl == null ? Duration.ofHours(8) : devTokenTtl;
    }
}
