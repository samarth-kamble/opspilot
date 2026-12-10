package com.opspilot.identity.auth.ratelimit;

import java.util.List;
import com.opspilot.identity.auth.exception.*;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.SessionSecurityProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class RefreshRateLimiter {
    private final StringRedisTemplate redis;
    private final SessionSecurityProperties properties;
    private final DefaultRedisScript<Long> script = new DefaultRedisScript<>();

    public RefreshRateLimiter(StringRedisTemplate redis, SessionSecurityProperties properties) {
        this.redis = redis;
        this.properties = properties;
        script.setLocation(new ClassPathResource("redis/login-limit.lua"));
        script.setResultType(Long.class);
    }

    public void check(String token, String trustedIp) {
        Long retry;
        try {
            retry = redis.execute(script, List.of(
                    "opspilot:identity:refresh:token:" + OpaqueTokens.hash(token == null ? "missing" : token),
                    "opspilot:identity:refresh:ip:" + OpaqueTokens.hash(trustedIp)),
                    Integer.toString(properties.refreshTokenLimit()), Integer.toString(properties.refreshIpLimit()),
                    Long.toString(properties.refreshWindow().toMillis()));
        } catch (DataAccessException failure) {
            throw new AbuseProtectionUnavailableException();
        }
        if (retry == null || retry < 0) throw new AbuseProtectionUnavailableException();
        if (retry > 0) throw new RefreshRateLimitException(Math.max(1, (retry + 999) / 1000));
    }
}
