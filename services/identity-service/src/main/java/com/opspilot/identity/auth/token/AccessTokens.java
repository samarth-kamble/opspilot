package com.opspilot.identity.auth.token;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import com.nimbusds.jose.jwk.RSAKey;
import com.opspilot.identity.config.AuthProperties;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Component;

@Component
public class AccessTokens {
    private final JwtEncoder encoder;
    private final AuthProperties properties;
    private final RSAKey key;
    private final Clock clock;

    public AccessTokens(JwtEncoder encoder, AuthProperties properties, RSAKey key, Clock clock) {
        this.encoder = encoder;
        this.properties = properties;
        this.key = key;
        this.clock = clock;
    }

    public String issue(UUID userId, UUID sessionId) {
        return issue(userId, sessionId, java.time.Instant.MAX);
    }

    public String issue(UUID userId, UUID sessionId, java.time.Instant absoluteExpiry) {
        return issue(userId, sessionId, absoluteExpiry, null);
    }

    public String issue(UUID userId, UUID sessionId, java.time.Instant absoluteExpiry,
            com.opspilot.identity.organization.service.OrganizationContext organization) {
        var issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var expiresAt = issuedAt.plusSeconds(properties.accessTtl().toSeconds());
        if (absoluteExpiry.isBefore(expiresAt)) expiresAt = absoluteExpiry.truncatedTo(ChronoUnit.SECONDS);
        var claims = JwtClaimsSet.builder().subject(userId.toString()).issuer(properties.issuer())
                .audience(java.util.List.of(properties.audience())).issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .id(UUID.randomUUID().toString()).claim("sid", sessionId.toString());
        if (organization != null) claims.claim("org_id", organization.organizationId().toString())
                .claim("role", organization.role().name());
        var header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).type("JWT").build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }
}
