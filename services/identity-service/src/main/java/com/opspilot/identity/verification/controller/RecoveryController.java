package com.opspilot.identity.verification.controller;

import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import com.opspilot.identity.auth.exception.AbuseProtectionUnavailableException;
import com.opspilot.identity.auth.ratelimit.RecoveryRateLimiter;
import com.opspilot.identity.email.service.EmailTasks;
import com.opspilot.identity.verification.dto.*;
import com.opspilot.identity.verification.enums.VerificationType;
import com.opspilot.identity.verification.service.RecoveryService;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class RecoveryController {
    private final RecoveryService recovery;
    private final RecoveryRateLimiter limiter;
    private final EmailTasks tasks;
    public RecoveryController(RecoveryService recovery, RecoveryRateLimiter limiter, EmailTasks tasks) {
        this.recovery = recovery; this.limiter = limiter; this.tasks = tasks;
    }
    @PostMapping("/resend-verification")
    public ResponseEntity<Map<String, String>> resend(@Valid @RequestBody EmailRequest body, HttpServletRequest request) {
        return enqueue(body, request, "resend", VerificationType.EMAIL_VERIFICATION);
    }
    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, String>> forgot(@Valid @RequestBody EmailRequest body, HttpServletRequest request) {
        return enqueue(body, request, "forgot", VerificationType.PASSWORD_RESET);
    }
    private ResponseEntity<Map<String, String>> enqueue(EmailRequest body, HttpServletRequest request, String action, VerificationType type) {
        limiter.check(action, body.email(), request.getRemoteAddr());
        try { tasks.submit(() -> recovery.request(body.email(), type)); }
        catch (RejectedExecutionException full) { throw new AbuseProtectionUnavailableException(); }
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(Map.of("message", "If eligible, an email will be sent. Check your inbox."));
    }
    @PostMapping("/verify-email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verify(@Valid @RequestBody TokenRequest body, HttpServletRequest request) {
        limiter.check("verify", body.token(), request.getRemoteAddr()); recovery.verify(body.token());
    }
    @PostMapping("/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@Valid @RequestBody ResetPasswordRequest body, HttpServletRequest request) {
        limiter.check("reset", body.token(), request.getRemoteAddr()); recovery.reset(body.token(), body.newPassword());
    }
}
