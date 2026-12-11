package com.opspilot.identity.config;

import java.time.Duration;
import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("identity.invitations")
public record InvitationProperties(@NotNull Duration ttl, @Min(1) int userLimit,
        @Min(1) int organizationLimit, @NotNull Duration rateWindow) {
    public InvitationProperties {
        if (ttl != null && (ttl.toSeconds() < 1 || ttl.compareTo(Duration.ofDays(30)) > 0))
            throw new IllegalArgumentException("Invitation expiry must be between one second and 30 days.");
        if (rateWindow != null && (rateWindow.toSeconds() < 1 || rateWindow.compareTo(Duration.ofDays(1)) > 0))
            throw new IllegalArgumentException("Invitation rate window must be between one second and one day.");
    }
}
