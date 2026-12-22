package com.opspilot.gateway.config;

import java.net.URI;
import java.util.*;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("opspilot.gateway")
public record GatewayProperties(URI identityUrl, URI jwksUrl, URI monitoringUrl, URI incidentUrl, String issuer, String audience, String serviceToken,
        List<String> allowedOrigins, int publicLimit, int userLimit, int oauthLimit, int jwksLimit,
        int windowSeconds, int bodyBytes, int headerBytes, int connectTimeoutMs, int responseTimeoutMs,
        int validationTimeoutMs, int webhookGlobalLimit, int webhookClientLimit, int webhookBodyBytes) {
    public GatewayProperties {
        for(URI uri:List.of(identityUrl,jwksUrl,monitoringUrl,incidentUrl))if(uri.getHost()==null||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null
                ||!Set.of("http","https").contains(uri.getScheme()))throw new IllegalArgumentException("Invalid fixed gateway upstream URL.");
        for (URI upstream : List.of(identityUrl, monitoringUrl, incidentUrl))
            if (!upstream.getRawPath().isEmpty() && !upstream.getRawPath().equals("/"))
                throw new IllegalArgumentException("Gateway upstream origins must not include a path.");
        if(serviceToken==null||serviceToken.length()<32||serviceToken.length()>256)throw new IllegalArgumentException("Configure a gateway service credential of 32–256 characters.");
        if(issuer==null||issuer.isBlank()||audience==null||audience.isBlank())throw new IllegalArgumentException("JWT issuer/audience required.");
        allowedOrigins=List.copyOf(allowedOrigins);
        if(allowedOrigins.isEmpty())throw new IllegalArgumentException("CORS origins required.");
        for(String origin:allowedOrigins){URI u=URI.create(origin);if(u.getHost()==null||u.getUserInfo()!=null||u.getQuery()!=null||u.getFragment()!=null
                ||(u.getRawPath()!=null&&!u.getRawPath().isEmpty())||!Set.of("http","https").contains(u.getScheme()))throw new IllegalArgumentException("Exact HTTP(S) CORS origins required.");}
        if(webhookGlobalLimit<1||webhookClientLimit<1||webhookBodyBytes<1||webhookBodyBytes>16384
                ||publicLimit<1||userLimit<1||oauthLimit<1||jwksLimit<1||windowSeconds<1||windowSeconds>3600
                ||bodyBytes<256||bodyBytes>1048576||headerBytes<1024||headerBytes>8192||connectTimeoutMs<100||connectTimeoutMs>10000
                ||responseTimeoutMs<100||responseTimeoutMs>60000||validationTimeoutMs<100||validationTimeoutMs>10000)
            throw new IllegalArgumentException("Invalid gateway resource limits.");
    }
    @Override public String toString(){return "GatewayProperties[redacted]";}
}
