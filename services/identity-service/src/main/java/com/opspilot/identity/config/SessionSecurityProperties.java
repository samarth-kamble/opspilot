package com.opspilot.identity.config;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("identity.sessions")
public record SessionSecurityProperties(@NotEmpty List<String> allowedOrigins,
        @Min(1) int refreshTokenLimit, @Min(1) int refreshIpLimit, @NotNull Duration refreshWindow) {
    public SessionSecurityProperties {
        if (allowedOrigins != null) {
            allowedOrigins = List.copyOf(allowedOrigins);
            for (String value : allowedOrigins) {
                URI origin = URI.create(value);
                if ((!"https".equals(origin.getScheme()) && !"http".equals(origin.getScheme()))
                        || origin.getHost() == null || origin.getUserInfo() != null
                        || (origin.getRawPath() != null && !origin.getRawPath().isEmpty())
                        || origin.getQuery() != null || origin.getFragment() != null) {
                    throw new IllegalArgumentException("Cookie-authentication origins must be exact HTTP(S) origins.");
                }
            }
        }
        if (refreshWindow != null && refreshWindow.toSeconds() < 1) {
            throw new IllegalArgumentException("Refresh rate window must be at least one second.");
        }
    }
}
