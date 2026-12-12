package com.opspilot.identity.internal.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Both gateway authentication and the existing JWT/session filters run before this handler. */
@RestController
@RequestMapping("/internal/v1/identity/sessions")
public class SessionValidationController {
    @PostMapping("/validate")
    public ResponseEntity<Void> validate() { return ResponseEntity.noContent().header("Cache-Control", "no-store").build(); }
}
