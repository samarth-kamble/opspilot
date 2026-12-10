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

    public ResponseCookie clear() { return create("", java.time.Duration.ZERO); }

    public String read(jakarta.servlet.http.HttpServletRequest request) {
        String token = null;
        int matches = 0;
        if (request.getCookies() != null) {
            for (var cookie : request.getCookies()) {
                if (cookie.getName().equals("opspilot_refresh")) {
                    matches++;
                    token = cookie.getValue();
                }
            }
        }
        return matches == 1 && token != null && token.matches("[A-Za-z0-9_-]{43}") ? token : null;
    }

    public ResponseCookie create(String token) { return create(token, properties.refreshTtl()); }

    public ResponseCookie create(String token, java.time.Duration remaining) {
        return ResponseCookie.from("opspilot_refresh", token).httpOnly(true)
                .secure(!environment.acceptsProfiles(Profiles.of("local-dev")))
                .sameSite("Strict").path("/api/v1/auth").maxAge(remaining.isNegative() ? java.time.Duration.ZERO : remaining).build();
    }
}
