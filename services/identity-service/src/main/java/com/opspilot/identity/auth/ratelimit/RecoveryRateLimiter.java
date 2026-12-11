package com.opspilot.identity.auth.ratelimit;

import java.util.List;
import com.opspilot.identity.auth.exception.AbuseProtectionUnavailableException;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.RecoveryProperties;
import com.opspilot.identity.exception.RecoveryRateLimitException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class RecoveryRateLimiter {
    private final StringRedisTemplate redis;
    private final RecoveryProperties properties;
    private final DefaultRedisScript<Long> script = new DefaultRedisScript<>();
    public RecoveryRateLimiter(StringRedisTemplate redis, RecoveryProperties properties) {
        this.redis = redis; this.properties = properties;
        script.setLocation(new ClassPathResource("redis/login-limit.lua")); script.setResultType(Long.class);
    }
    public void check(String action, String identifier, String ip) {
        var limits = properties.limits().get(action);
        Long retry;
        try {
            retry = redis.execute(script, List.of("opspilot:identity:recovery:" + action + ":id:" + OpaqueTokens.hash(identifier),
                    "opspilot:identity:recovery:" + action + ":ip:" + OpaqueTokens.hash(ip)),
                    Integer.toString(limits.identifier()), Integer.toString(limits.ip()), Long.toString(properties.rateWindow().toMillis()));
        } catch (DataAccessException failure) { throw new AbuseProtectionUnavailableException(); }
        if (retry == null || retry < 0) throw new AbuseProtectionUnavailableException();
        if (retry > 0) throw new RecoveryRateLimitException(Math.max(1, (retry + 999) / 1000));
    }
}
