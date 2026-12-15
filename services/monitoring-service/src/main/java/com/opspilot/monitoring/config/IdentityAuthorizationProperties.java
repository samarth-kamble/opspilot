package com.opspilot.monitoring.config;

import java.net.URI;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("monitoring.identity")
public record IdentityAuthorizationProperties(URI baseUrl, String issuer, String audience, String serviceToken) {
    public IdentityAuthorizationProperties {
        if (baseUrl == null || baseUrl.getHost() == null || baseUrl.getRawUserInfo() != null ||
                baseUrl.getRawQuery() != null || baseUrl.getRawFragment() != null ||
                !baseUrl.getRawPath().matches("/?") ||
                !("https".equals(baseUrl.getScheme()) || "http".equals(baseUrl.getScheme()))) {
            throw new IllegalArgumentException("Monitoring requires a valid Identity origin.");
        }
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("Monitoring requires an Identity token issuer and audience.");
        }
        if (serviceToken == null) serviceToken = "";
        if (!serviceToken.isEmpty() && !serviceToken.matches("[!-~]{32,256}")) {
            throw new IllegalArgumentException("Monitoring requires a valid service credential.");
        }
    }

    @Override
    public String toString() { return "IdentityAuthorizationProperties[redacted]"; }
}
