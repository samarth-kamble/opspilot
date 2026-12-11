package com.opspilot.identity.invitation.service;

import java.util.*;
import com.opspilot.identity.auth.exception.AbuseProtectionUnavailableException;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.InvitationProperties;
import com.opspilot.identity.exception.InvitationRateLimitException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class InvitationRateLimiter {
    private final StringRedisTemplate redis;
    private final InvitationProperties properties;
    private final DefaultRedisScript<Long> script = new DefaultRedisScript<>();
    public InvitationRateLimiter(StringRedisTemplate redis, InvitationProperties properties) {
        this.redis = redis; this.properties = properties;
        script.setLocation(new ClassPathResource("redis/login-limit.lua"));
        script.setResultType(Long.class);
    }
    public void check(UUID user, UUID organization) {
        Long retry;
        try {
            retry = redis.execute(script, List.of(
                    "opspilot:identity:invitation:user:" + OpaqueTokens.hash(user.toString()),
                    "opspilot:identity:invitation:organization:" + OpaqueTokens.hash(organization.toString())),
                    Integer.toString(properties.userLimit()), Integer.toString(properties.organizationLimit()),
                    Long.toString(properties.rateWindow().toMillis()));
        } catch (DataAccessException failure) { throw new AbuseProtectionUnavailableException(); }
        if (retry == null || retry < 0) throw new AbuseProtectionUnavailableException();
        if (retry > 0) throw new InvitationRateLimitException(Math.max(1, (retry + 999) / 1000));
    }
}
