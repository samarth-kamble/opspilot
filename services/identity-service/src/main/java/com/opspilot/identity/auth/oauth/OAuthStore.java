package com.opspilot.identity.auth.oauth;

import java.time.Duration;
import java.util.*;
import com.opspilot.identity.auth.exception.AbuseProtectionUnavailableException;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.OAuthProperties;
import com.opspilot.identity.exception.RecoveryRateLimitException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class OAuthStore {
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final OpaqueTokens tokens;
    private final OAuthProperties properties;
    private final DefaultRedisScript<String> consume = new DefaultRedisScript<>("""
            local value = redis.call('GET', KEYS[1])
            if not value then return nil end
            local data = cjson.decode(value)
            if data.binding ~= ARGV[1] or data.provider ~= ARGV[2] then return nil end
            redis.call('DEL', KEYS[1])
            return data.payload
            """, String.class);
    private final DefaultRedisScript<Long> limits = new DefaultRedisScript<>();
    public OAuthStore(StringRedisTemplate redis, JsonMapper json, OpaqueTokens tokens, OAuthProperties properties) {
        this.redis = redis; this.json = json; this.tokens = tokens; this.properties = properties;
        limits.setLocation(new ClassPathResource("redis/login-limit.lua")); limits.setResultType(Long.class);
    }
    public String put(String kind, String provider, String browser, Object payload, int seconds) {
        try {
            String secret = tokens.generate();
            String value = json.writeValueAsString(Map.of("binding", OpaqueTokens.hash(browser), "provider", provider,
                    "payload", json.writeValueAsString(payload)));
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(kind, secret), value, Duration.ofSeconds(seconds))))
                throw new AbuseProtectionUnavailableException();
            return secret;
        } catch (org.springframework.dao.DataAccessException failure) { throw new AbuseProtectionUnavailableException(); }
    }
    public <T> T take(String kind, String provider, String browser, String secret, Class<T> type) {
        if (browser == null || secret == null || !secret.matches("[A-Za-z0-9_-]{43}")) throw OAuthFailure.invalid();
        try {
            String payload = redis.execute(consume, List.of(key(kind, secret)), OpaqueTokens.hash(browser), provider);
            if (payload == null) throw OAuthFailure.invalid();
            return json.readValue(payload, type);
        } catch (org.springframework.dao.DataAccessException failure) { throw new AbuseProtectionUnavailableException(); }
    }
    public void limit(String action, String browser, String ip) {
        try {
            Long retry = redis.execute(limits, List.of("opspilot:identity:oauth:"+action+":browser:"+OpaqueTokens.hash(browser),
                    "opspilot:identity:oauth:"+action+":ip:"+OpaqueTokens.hash(ip)), Integer.toString(properties.browserLimit()),
                    Integer.toString(properties.ipLimit()), "300000");
            if (retry == null || retry < 0) throw new AbuseProtectionUnavailableException();
            if (retry > 0) throw new RecoveryRateLimitException(Math.max(1, (retry+999)/1000));
        } catch (org.springframework.dao.DataAccessException failure) { throw new AbuseProtectionUnavailableException(); }
    }
    private String key(String kind, String secret) { return "opspilot:identity:oauth:"+kind+":"+OpaqueTokens.hash(secret); }
}
