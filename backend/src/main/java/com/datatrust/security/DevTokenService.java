package com.datatrust.security;

import java.time.Clock;
import java.time.Instant;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Issues HS256 dev tokens for seeded personas ({@code AUTH_MODE=dev} only). */
public class DevTokenService {

    public static final String ISSUER = "datatrust-dev";

    public record DevToken(String token, Instant expiresAt) {
    }

    private final NimbusJwtEncoder encoder;
    private final AuthProperties props;
    private final Clock clock;

    public DevTokenService(AuthProperties props, Clock clock) {
        this.props = props;
        this.clock = clock;
        this.encoder = NimbusJwtEncoder.withSecretKey(secretKey(props.devSecret())).build();
    }

    public static SecretKeySpec secretKey(String secret) {
        if (secret == null || secret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("JWT_DEV_SECRET must be at least 32 bytes");
        }
        return new SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256");
    }

    public DevToken issue(DevPersonas.Persona p) {
        Instant now = clock.instant();
        Instant exp = now.plus(props.ttl());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(p.id())
                .issuedAt(now)
                .expiresAt(exp)
                .claim("name", p.name())
                .claim("persona", p.persona())
                .claim("roles", p.roles())
                .claim("domains", p.domains())
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new DevToken(token, exp);
    }
}
