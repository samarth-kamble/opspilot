package com.opspilot.identity.config;

import java.io.IOException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties.class)
public class JwtConfig {
    @Bean
    Clock authenticationClock() { return Clock.systemUTC(); }

    @Bean
    RSAKey signingKey(AuthProperties properties) throws Exception {
        RSAPrivateKey privateKey;
        RSAPublicKey publicKey;
        try (var input = properties.privateKey().getInputStream()) {
            privateKey = RsaKeyConverters.pkcs8().convert(input);
        }
        try (var input = properties.publicKey().getInputStream()) {
            publicKey = RsaKeyConverters.x509().convert(input);
        }
        if (privateKey == null || publicKey == null || publicKey.getModulus().bitLength() < 2048
                || !privateKey.getModulus().equals(publicKey.getModulus())
                || (privateKey instanceof RSAPrivateCrtKey crt
                && !crt.getPublicExponent().equals(publicKey.getPublicExponent()))) {
            throw new IOException("JWT signing keys must be a matching RSA pair of at least 2048 bits.");
        }
        RSAKey key = new RSAKey.Builder(publicKey).privateKey(privateKey)
                .keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256).build();
        return new RSAKey.Builder(key).keyID(key.computeThumbprint().toString()).build();
    }

    @Bean
    JwtEncoder jwtEncoder(RSAKey key) {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
    }

    @Bean
    JwtDecoder jwtDecoder(RSAKey key, AuthProperties properties, Clock clock) throws Exception {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey())
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ofSeconds(30));
        timestamps.setClock(clock);
        OAuth2TokenValidator<Jwt> claims = jwt -> {
            try {
                UUID.fromString(jwt.getSubject());
                UUID.fromString(jwt.getId());
                UUID.fromString(jwt.getClaimAsString("sid"));
                String org = jwt.getClaimAsString("org_id");
                String role = jwt.getClaimAsString("role");
                if (org != null || role != null) {
                    UUID.fromString(org);
                    com.opspilot.identity.membership.enums.MembershipRole.valueOf(role);
                }
                if (jwt.getIssuedAt() == null || jwt.getExpiresAt() == null
                        || !jwt.getExpiresAt().isAfter(jwt.getIssuedAt())
                        || jwt.getIssuedAt().isAfter(clock.instant().plusSeconds(30))
                        || !jwt.getAudience().contains(properties.audience())) {
                    return invalidClaims();
                }
                return OAuth2TokenValidatorResult.success();
            } catch (RuntimeException failure) {
                return invalidClaims();
            }
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps,
                new JwtIssuerValidator(properties.issuer()), claims));
        return decoder;
    }

    private static OAuth2TokenValidatorResult invalidClaims() {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid access token.", null));
    }
}
