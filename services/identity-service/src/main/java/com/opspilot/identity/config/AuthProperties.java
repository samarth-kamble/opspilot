package com.opspilot.identity.config;

import java.time.Duration;
import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.io.Resource;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("identity.auth")
public record AuthProperties(
        @NotBlank String issuer, @NotBlank String audience,
        @NotNull Resource privateKey, @NotNull Resource publicKey,
        @NotNull Duration accessTtl, @NotNull Duration refreshTtl,
        @Min(1) int accountLimit, @Min(1) int ipLimit, @NotNull Duration rateWindow) {
    public AuthProperties {
        for (Duration duration : new Duration[]{accessTtl, refreshTtl, rateWindow}) {
            if (duration != null && (duration.toSeconds() < 1 || duration.toMillis() < 1000)) {
                throw new IllegalArgumentException("Authentication durations must be at least one second.");
            }
        }
    }
}
