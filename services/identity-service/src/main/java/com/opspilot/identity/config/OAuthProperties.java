package com.opspilot.identity.config;

import java.net.URI;
import java.util.*;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("identity.oauth")
public record OAuthProperties(URI frontendUrl, int stateSeconds, int exchangeSeconds, int reauthSeconds,
        int browserLimit, int ipLimit, Map<String, ProviderSettings> providers) {
    public OAuthProperties {
        if (stateSeconds < 30 || stateSeconds > 600 || exchangeSeconds < 10 || exchangeSeconds > 120
                || reauthSeconds < 30 || reauthSeconds > 300 || browserLimit < 1 || ipLimit < 1)
            throw new IllegalArgumentException("Invalid OAuth lifetime or rate settings.");
        validateUrl(frontendUrl);
        if (!providers.keySet().equals(Set.of("google", "github"))) throw new IllegalArgumentException("Expected Google and GitHub settings.");
        providers = Map.copyOf(providers);
    }
    public record ProviderSettings(boolean enabled, String clientId, String clientSecret, URI callbackUrl,
            URI authorizationUri, URI tokenUri, URI userUri, URI emailsUri, URI jwksUri, String issuer) {
        @Override public String toString() { return "ProviderSettings[redacted]"; }
    }
    public static void validateUrl(URI uri) {
        if (uri == null || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null
                || uri.getQuery() != null || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())))
            throw new IllegalArgumentException("OAuth URLs must be fixed HTTP(S) URLs without userinfo, query or fragment.");
    }
    @Override public String toString() { return "OAuthProperties[redacted]"; }
}
