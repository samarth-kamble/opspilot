package com.opspilot.identity.auth.token;

import java.time.Duration;
import com.opspilot.identity.auth.exception.AbuseProtectionUnavailableException;
import com.opspilot.identity.auth.ratelimit.LoginRateLimiter;
import com.opspilot.identity.config.AuthProperties;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LoginRateLimiterFailureTests {
    @Test
    void connectionFailureNeverBypassesAbuseProtection() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        doThrow(new RedisConnectionFailureException("Synthetic connection failure"))
                .when(redis).execute(any(RedisScript.class), anyList(), any(Object[].class));
        var resource = new ByteArrayResource(new byte[0]);
        var properties = new AuthProperties("https://identity.example", "opspilot-api", resource, resource,
                Duration.ofMinutes(15), Duration.ofDays(7), 10, 100, Duration.ofMinutes(15));
        assertThatThrownBy(() -> new LoginRateLimiter(redis, properties).check("user@example.com", "192.0.2.1"))
                .isInstanceOf(AbuseProtectionUnavailableException.class)
                .hasMessage("Authentication is temporarily unavailable.");
    }
}
