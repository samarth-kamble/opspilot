package com.opspilot.identity.config;

import java.net.URI;
import java.util.*;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OAuthProperties.class)
public class OAuthConfig {
    @Bean InitializingBean oauthConfigurationPolicy(OAuthProperties properties, Environment environment) {
        return () -> {
            boolean local = Arrays.asList(environment.getActiveProfiles()).contains("local-dev");
            for (var entry : properties.providers().entrySet()) {
                var provider = entry.getValue();
                if (!provider.enabled()) continue;
                if (provider.clientId() == null || provider.clientId().isBlank() || provider.clientSecret() == null || provider.clientSecret().isBlank())
                    throw new IllegalArgumentException("Enabled OAuth providers require external client credentials.");
                OAuthProperties.validateUrl(provider.callbackUrl());
                if (!provider.callbackUrl().getPath().equals("/api/v1/auth/oauth/" + entry.getKey() + "/callback"))
                    throw new IllegalArgumentException("OAuth callback path must match the selected provider.");
                var urls = new ArrayList<URI>(List.of(properties.frontendUrl(), provider.callbackUrl(), provider.authorizationUri(), provider.tokenUri()));
                if (entry.getKey().equals("google")) urls.addAll(List.of(provider.jwksUri(), URI.create(provider.issuer())));
                else urls.addAll(List.of(provider.userUri(), provider.emailsUri()));
                for (URI url : urls) {
                    OAuthProperties.validateUrl(url);
                    if (!"https".equals(url.getScheme()) && !(local && Set.of("localhost", "127.0.0.1", "[::1]").contains(url.getHost())))
                        throw new IllegalArgumentException("OAuth requires HTTPS except explicit local loopback development.");
                }
            }
        };
    }
}
