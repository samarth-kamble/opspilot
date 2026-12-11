package com.opspilot.identity.config;

import java.net.URI;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("identity.email")
public record EmailProperties(boolean enabled, @NotNull URI frontendBaseUrl, @NotBlank @Email String from,
        @NotNull @Valid Smtp smtp) {
    public EmailProperties {
        if (frontendBaseUrl != null && (frontendBaseUrl.getHost() == null || frontendBaseUrl.getUserInfo() != null
                || frontendBaseUrl.getQuery() != null || frontendBaseUrl.getFragment() != null
                || !("https".equals(frontendBaseUrl.getScheme()) || "http".equals(frontendBaseUrl.getScheme()))))
            throw new IllegalArgumentException("A trusted HTTP(S) frontend base URL is required.");
    }
    public record Smtp(@NotBlank String host, @Min(1) @Max(65535) int port, String username, String password,
            boolean auth, boolean starttls, boolean ssl, @Min(100) @Max(30000) int connectionTimeout,
            @Min(100) @Max(30000) int readTimeout, @Min(100) @Max(30000) int writeTimeout) {
        @Override public String toString() { return "Smtp[redacted]"; }
    }
    @Override public String toString() { return "EmailProperties[redacted]"; }
}
