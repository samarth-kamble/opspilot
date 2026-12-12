package com.opspilot.identity.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("identity.gateway")
public record IdentityGatewayProperties(String serviceToken) {
    public IdentityGatewayProperties {
        if (serviceToken == null) serviceToken = "";
        if (!serviceToken.isEmpty() && (serviceToken.length() < 32 || serviceToken.length() > 256))
            throw new IllegalArgumentException("Gateway credential must contain 32–256 characters.");
    }
    @Override public String toString() { return "IdentityGatewayProperties[redacted]"; }
}
