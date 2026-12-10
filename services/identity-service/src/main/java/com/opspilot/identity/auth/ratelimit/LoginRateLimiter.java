package com.opspilot.identity.auth.ratelimit;

import java.util.List;
import com.opspilot.identity.auth.exception.*;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.AuthProperties;
import com.opspilot.identity.user.entity.User;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class LoginRateLimiter {
    private final StringRedisTemplate redis;
    private final AuthProperties properties;
    private final DefaultRedisScript<Long> script = new DefaultRedisScript<>();

    public LoginRateLimiter(StringRedisTemplate redis, AuthProperties properties) {
        this.redis = redis;
        this.properties = properties;
        script.setLocation(new ClassPathResource("redis/login-limit.lua"));
        script.setResultType(Long.class);
    }

    public void check(String email, String trustedIp) {
        // No plaintext account identifiers/IPs in Redis keys; never log these keys.
        List<String> keys = List.of("opspilot:identity:login:account:" + OpaqueTokens.hash(User.normalizeEmail(email)),
                "opspilot:identity:login:ip:" + OpaqueTokens.hash(trustedIp));
        Long retry;
        try {
            retry = redis.execute(script, keys, Integer.toString(properties.accountLimit()),
                    Integer.toString(properties.ipLimit()), Long.toString(properties.rateWindow().toMillis()));
        } catch (DataAccessException failure) {
            throw new AbuseProtectionUnavailableException();
        }
        if (retry == null || retry < 0) throw new AbuseProtectionUnavailableException();
        if (retry > 0) throw new LoginRateLimitException(Math.max(1, (retry + 999) / 1000));
    }
}
