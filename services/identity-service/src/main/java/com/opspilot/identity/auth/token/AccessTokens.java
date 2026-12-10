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
        var issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        var claims = JwtClaimsSet.builder().subject(userId.toString()).issuer(properties.issuer())
                .audience(java.util.List.of(properties.audience())).issuedAt(issuedAt)
                .expiresAt(issuedAt.plusSeconds(properties.accessTtl().toSeconds()))
                .id(UUID.randomUUID().toString()).claim("sid", sessionId.toString()).build();
        var header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).type("JWT").build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
