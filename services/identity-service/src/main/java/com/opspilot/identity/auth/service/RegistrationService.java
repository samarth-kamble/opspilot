package com.opspilot.identity.auth.service;

import com.opspilot.identity.account.entity.Account;
import com.opspilot.identity.account.enums.Provider;
import com.opspilot.identity.account.repository.AccountRepository;
import com.opspilot.identity.auth.dto.RegisterRequest;
import com.opspilot.identity.auth.dto.RegisterResponse;
import com.opspilot.identity.auth.exception.DuplicateEmailException;
import com.opspilot.identity.user.entity.User;
import com.opspilot.identity.user.repository.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

@Service
@Validated
public class RegistrationService {
    private final UserRepository users;
    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final com.opspilot.identity.verification.service.RecoveryService recovery;

    public RegistrationService(UserRepository users, AccountRepository accounts, PasswordEncoder passwords,
            com.opspilot.identity.verification.service.RecoveryService recovery) {
        this.recovery = recovery;
        this.users = users;
        this.accounts = accounts;
        this.passwords = passwords;
    }

    @Transactional
    public RegisterResponse register(@NotNull @Valid RegisterRequest request) {
        String email = User.normalizeEmail(request.email());
        if (users.findByEmail(email).isPresent()) {
            throw new DuplicateEmailException();
        }
        String encodedPassword = passwords.encode(request.password());
        User user = new User();
        user.setName(request.name());
        user.setEmail(email);
        user.setEmailVerified(false);
        try {
            // Flush here so a concurrent email collision is identified specifically
            // as a user-email conflict, not confused with a later account failure.
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException constraint
                        && ("users_email_key".equals(constraint.getConstraintName())
                        || "users_email_case_insensitive".equals(constraint.getConstraintName()))) {
                    throw new DuplicateEmailException();
                }
            }
            throw failure;
        }
        Account account = new Account();
        account.setUserId(user.getId());
        account.setAccountId(user.getId().toString());
        account.setProvider(Provider.CREDENTIAL);
        account.setPasswordHash(encodedPassword);
        accounts.saveAndFlush(account);
        recovery.registered(user);
        return new RegisterResponse(user.getId(), user.getName(), user.getEmail(), user.isEmailVerified());
    }
}
