package com.opspilot.identity.auth.controller;

import java.net.InetAddress;
import com.opspilot.identity.auth.dto.*;
import com.opspilot.identity.auth.service.LoginService;
import com.opspilot.identity.auth.token.RefreshCookies;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class LoginController {
    private final LoginService logins;
    private final RefreshCookies cookies;

    public LoginController(LoginService logins, RefreshCookies cookies) {
        this.logins = logins;
        this.cookies = cookies;
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest body,
            HttpServletRequest request) throws Exception {
        // Use only the socket peer. Forwarded-header processing is explicitly off.
        var result = logins.login(body, InetAddress.getByName(request.getRemoteAddr()),
                request.getHeader("User-Agent"));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, cookies.create(result.refreshToken()).toString())
                .body(result.response());
    }
}
