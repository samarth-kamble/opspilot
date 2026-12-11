package com.opspilot.identity.config;

import java.time.Duration;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("identity.recovery")
public record RecoveryProperties(@NotNull Duration verificationTtl, @NotNull Duration resetTtl,
        @NotNull Duration rateWindow, @NotNull Map<String, @Valid Limit> limits) {
    public RecoveryProperties {
        for (Duration value : new Duration[]{verificationTtl, resetTtl, rateWindow})
            if (value != null && (value.toSeconds() < 1 || value.compareTo(Duration.ofDays(7)) > 0))
                throw new IllegalArgumentException("Recovery durations must be between one second and seven days.");
        if (limits != null && !limits.keySet().containsAll(Set.of("registration", "resend", "forgot", "verify", "reset")))
            throw new IllegalArgumentException("All recovery rate policies must be configured.");
    }
    public record Limit(@Min(1) int identifier, @Min(1) int ip) {}
}
