package com.opspilot.identity.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("identity.gateway")
public record IdentityGatewayProperties(String serviceToken, String monitoringToken) {
    public IdentityGatewayProperties {
        if (serviceToken == null) serviceToken = "";
        if (monitoringToken == null) monitoringToken = "";
        if (!serviceToken.isEmpty() && (serviceToken.length() < 32 || serviceToken.length() > 256))
            throw new IllegalArgumentException("Gateway credential must contain 32–256 characters.");
        if (!monitoringToken.isEmpty() && (monitoringToken.length() < 32 || monitoringToken.length() > 256
                || monitoringToken.equals(serviceToken)))
            throw new IllegalArgumentException("Monitoring requires a distinct credential of 32–256 characters.");
    }
    @Override public String toString() { return "IdentityGatewayProperties[redacted]"; }
}
