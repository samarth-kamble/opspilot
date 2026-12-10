package com.opspilot.identity.auth.controller;

import java.net.InetAddress;
import java.time.*;
import java.util.*;
import com.opspilot.identity.auth.dto.LoginResponse;
import com.opspilot.identity.auth.token.RefreshCookies;
import com.opspilot.identity.session.dto.SessionResponse;
import com.opspilot.identity.session.service.SessionLifecycleService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class SessionLifecycleController {
    private final SessionLifecycleService sessions;
    private final RefreshCookies cookies;
    private final Clock clock;

    public SessionLifecycleController(SessionLifecycleService sessions, RefreshCookies cookies, Clock clock) {
        this.sessions = sessions;
        this.cookies = cookies;
        this.clock = clock;
    }

    @PostMapping("/refresh")
    public ResponseEntity<LoginResponse> refresh(HttpServletRequest request) throws Exception {
        var result = sessions.refresh(cookies.read(request), InetAddress.getByName(request.getRemoteAddr()),
                request.getHeader("User-Agent"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookies.create(result.refreshToken(),
                        Duration.between(clock.instant(), result.expiresAt())).toString()).body(result.response());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        sessions.logout(cookies.read(request));
        return cleared();
    }

    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(@AuthenticationPrincipal Jwt jwt) {
        sessions.logoutAll(UUID.fromString(jwt.getSubject()));
        return cleared();
    }

    @GetMapping("/sessions")
    public List<SessionResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return sessions.list(UUID.fromString(jwt.getSubject()));
    }

    @DeleteMapping("/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        sessions.revoke(UUID.fromString(jwt.getSubject()), id);
    }

    private ResponseEntity<Void> cleared() {
        return ResponseEntity.noContent().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.SET_COOKIE, cookies.clear().toString()).build();
    }
}
