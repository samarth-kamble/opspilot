package com.opspilot.identity.verification.service;

import java.time.*;
import java.util.*;
import com.opspilot.identity.account.enums.Provider;
import com.opspilot.identity.account.repository.AccountRepository;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.RecoveryProperties;
import com.opspilot.identity.email.service.EmailService;
import com.opspilot.identity.exception.RecoveryTokenException;
import com.opspilot.identity.session.repository.SessionRepository;
import com.opspilot.identity.user.entity.User;
import com.opspilot.identity.user.repository.UserRepository;
import com.opspilot.identity.verification.entity.Verification;
import com.opspilot.identity.verification.enums.VerificationType;
import com.opspilot.identity.verification.repository.VerificationRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class RecoveryService {
    private final UserRepository users;
    private final AccountRepository accounts;
    private final VerificationRepository verifications;
    private final SessionRepository sessions;
    private final OpaqueTokens tokens;
    private final PasswordEncoder passwords;
    private final EmailService email;
    private final RecoveryProperties properties;
    private final Clock clock;
    public RecoveryService(UserRepository users, AccountRepository accounts, VerificationRepository verifications,
            SessionRepository sessions, OpaqueTokens tokens, PasswordEncoder passwords, EmailService email,
            RecoveryProperties properties, Clock clock) {
        this.users = users; this.accounts = accounts; this.verifications = verifications; this.sessions = sessions;
        this.tokens = tokens; this.passwords = passwords; this.email = email; this.properties = properties; this.clock = clock;
    }
    public void registered(User user) { issue(user, VerificationType.EMAIL_VERIFICATION); }

    public void request(String address, VerificationType type) {
        // No User entity is cached while waiting for its lock.
        var id = users.findIdByEmail(User.normalizeEmail(address));
        if (id.isEmpty()) return;
        User user = users.lockById(id.get()).filter(u -> u.isActive()).orElse(null);
        if (user == null || !user.getEmail().equals(User.normalizeEmail(address)) || (type == VerificationType.EMAIL_VERIFICATION && user.isEmailVerified())) return;
        if (type == VerificationType.PASSWORD_RESET && accounts.findByProviderAndAccountId(Provider.CREDENTIAL, user.getId().toString())
                .filter(a -> a.getUserId().equals(user.getId()) && a.getPasswordHash() != null).isEmpty()) return;
        issue(user, type);
    }
    private void issue(User user, VerificationType type) {
        String identifier = user.getId().toString();
        verifications.consumeOutstanding(identifier, type, clock.instant());
        String token = tokens.generate();
        Verification verification = new Verification();
        verification.setIdentifier(identifier); verification.setType(type); verification.setValueHash(OpaqueTokens.hash(token));
        verification.setExpiresAt(clock.instant().plus(type == VerificationType.EMAIL_VERIFICATION ? properties.verificationTtl() : properties.resetTtl()));
        verifications.saveAndFlush(verification);
        boolean verify = type == VerificationType.EMAIL_VERIFICATION;
        email.afterCommit(user.getEmail(), verify ? "verification" : "password-reset",
                verify ? "Verify your OpsPilot email" : "Reset your OpsPilot password", Map.of("name", user.getName(),
                "link", email.link(verify ? "/verify-email" : "/reset-password", token), "expires", verification.getExpiresAt().toString()));
    }
    public void verify(String token) {
        User user = owner(token, VerificationType.EMAIL_VERIFICATION);
        Verification verification = usable(token, VerificationType.EMAIL_VERIFICATION, user);
        user.setEmailVerified(true);
        verification.setConsumedAt(clock.instant());
        users.saveAndFlush(user); verifications.saveAndFlush(verification);
        verifications.consumeOutstanding(user.getId().toString(), VerificationType.EMAIL_VERIFICATION, clock.instant());
    }
    public void reset(String token, String newPassword) {
        User user = owner(token, VerificationType.PASSWORD_RESET);
        Verification verification = usable(token, VerificationType.PASSWORD_RESET, user);
        var account = accounts.findByProviderAndAccountId(Provider.CREDENTIAL, user.getId().toString())
                .filter(a -> a.getUserId().equals(user.getId()) && a.getPasswordHash() != null).orElseThrow(RecoveryTokenException::new);
        account.setPasswordHash(passwords.encode(newPassword));
        accounts.saveAndFlush(account);
        verification.setConsumedAt(clock.instant()); verifications.saveAndFlush(verification);
        verifications.consumeOutstanding(user.getId().toString(), VerificationType.PASSWORD_RESET, clock.instant());
        // Capture safe values before revokeAll clears the persistence context.
        String recipient = user.getEmail(), name = user.getName();
        sessions.revokeAll(user.getId(), clock.instant());
        email.afterCommit(recipient, "password-changed", "Your OpsPilot password changed", Map.of("name", name,
                "link", email.link("/login", null), "expires", "This notification has no token or expiration."));
    }
    private User owner(String token, VerificationType type) {
        String identifier = verifications.identifierForHash(OpaqueTokens.hash(token), type).orElseThrow(RecoveryTokenException::new);
        UUID id;
        try { id = UUID.fromString(identifier); } catch (IllegalArgumentException invalid) { throw new RecoveryTokenException(); }
        return users.lockById(id).filter(u -> u.isActive()).orElseThrow(RecoveryTokenException::new);
    }
    private Verification usable(String token, VerificationType type, User user) {
        return verifications.findByValueHashAndType(OpaqueTokens.hash(token), type)
                .filter(v -> v.getIdentifier().equals(user.getId().toString()) && v.getConsumedAt() == null
                        && v.getExpiresAt().isAfter(clock.instant())).orElseThrow(RecoveryTokenException::new);
    }
}
