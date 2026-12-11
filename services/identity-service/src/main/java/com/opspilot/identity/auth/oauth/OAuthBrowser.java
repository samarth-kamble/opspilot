package com.opspilot.identity.auth.oauth;

import jakarta.servlet.http.*;
import org.springframework.core.env.*;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

@Component
public class OAuthBrowser {
    private final boolean local;
    public OAuthBrowser(Environment environment) { local = environment.acceptsProfiles(Profiles.of("local-dev")); }
    public String name() { return local ? "opspilot_oauth_browser" : "__Host-opspilot_oauth"; }
    public String read(HttpServletRequest request) {
        String value = null; int count = 0;
        if (request.getCookies() != null) for (var cookie : request.getCookies()) if (cookie.getName().equals(name())) { value=cookie.getValue();count++; }
        return count == 1 && value != null && value.matches("[A-Za-z0-9_-]{43}") ? value : null;
    }
    public ResponseCookie cookie(String value) {
        return ResponseCookie.from(name(), value).httpOnly(true).secure(!local).sameSite("Lax").path("/").maxAge(600).build();
    }
}
