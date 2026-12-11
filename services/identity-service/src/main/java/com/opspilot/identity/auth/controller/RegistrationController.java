package com.opspilot.identity.auth.controller;

import com.opspilot.identity.auth.dto.RegisterRequest;
import com.opspilot.identity.auth.dto.RegisterResponse;
import com.opspilot.identity.auth.service.RegistrationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class RegistrationController {
    private final RegistrationService registrations;
    private final com.opspilot.identity.auth.ratelimit.RecoveryRateLimiter limiter;

    public RegistrationController(RegistrationService registrations, com.opspilot.identity.auth.ratelimit.RecoveryRateLimiter limiter) {
        this.limiter = limiter;
        this.registrations = registrations;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest request, jakarta.servlet.http.HttpServletRequest http) {
        limiter.check("registration", request.email(), http.getRemoteAddr());
        return registrations.register(request);
    }
}
