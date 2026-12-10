package com.opspilot.identity.auth.token;

import com.opspilot.identity.config.AuthProperties;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

@Component
public class RefreshCookies {
    private final AuthProperties properties;
    private final Environment environment;

    public RefreshCookies(AuthProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    public ResponseCookie create(String token) {
        return ResponseCookie.from("opspilot_refresh", token).httpOnly(true)
                .secure(!environment.acceptsProfiles(Profiles.of("local-dev")))
                .sameSite("Strict").path("/api/v1/auth").maxAge(properties.refreshTtl()).build();
    }
}
