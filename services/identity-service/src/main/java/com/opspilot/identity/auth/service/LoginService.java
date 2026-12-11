package com.opspilot.identity.auth.service;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.UUID;
import java.util.regex.Pattern;
import com.opspilot.identity.account.enums.Provider;
import com.opspilot.identity.account.repository.AccountRepository;
import com.opspilot.identity.auth.dto.*;
import com.opspilot.identity.auth.exception.InvalidCredentialsException;
import com.opspilot.identity.auth.ratelimit.LoginRateLimiter;
import com.opspilot.identity.auth.token.*;
import com.opspilot.identity.config.AuthProperties;
import com.opspilot.identity.session.entity.Session;
import com.opspilot.identity.session.repository.SessionRepository;
import com.opspilot.identity.user.repository.UserRepository;
import jakarta.validation.Valid;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

@Service
@Validated
public class LoginService {
    private static final Pattern BCRYPT = Pattern.compile("^\\$2[aby]\\$(0[4-9]|[12][0-9]|3[01])\\$[./A-Za-z0-9]{53}$");
    private final UserRepository users;
    private final AccountRepository accounts;
    private final SessionRepository sessions;
    private final PasswordEncoder passwords;
    private final LoginRateLimiter limiter;
    private final OpaqueTokens opaqueTokens;
    private final AccessTokens accessTokens;
    private final AuthProperties properties;
    private final Clock clock;
    private final String dummyHash;

    public LoginService(UserRepository users, AccountRepository accounts, SessionRepository sessions,
            PasswordEncoder passwords, LoginRateLimiter limiter, OpaqueTokens opaqueTokens,
            AccessTokens accessTokens, AuthProperties properties, Clock clock) {
        this.users = users;
        this.accounts = accounts;
        this.sessions = sessions;
        this.passwords = passwords;
        this.limiter = limiter;
        this.opaqueTokens = opaqueTokens;
        this.accessTokens = accessTokens;
        this.properties = properties;
        this.clock = clock;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public LoginResult login(@Valid LoginRequest request, InetAddress ip, String userAgent) {
        limiter.check(request.email(), ip.getHostAddress());
        var user = users.findByEmail(request.email()).orElse(null);
        UUID userId = user == null ? new UUID(0, 0) : user.getId();
        var account = accounts.findByProviderAndAccountId(Provider.CREDENTIAL, userId.toString()).orElse(null);
        String storedHash = account == null ? null : account.getPasswordHash();
        boolean validHash = storedHash != null && BCRYPT.matcher(storedHash).matches();
        boolean usablePassword = StandardCharsets.UTF_8.newEncoder().canEncode(request.password())
                && request.password().getBytes(StandardCharsets.UTF_8).length <= 72;
        // Always do one BCrypt verification, including unknown, inactive, missing
        // credential and malformed-hash accounts. Do not short-circuit this call.
        boolean matches = passwords.matches(usablePassword ? request.password() : "invalid-overlong-password",
                validHash ? storedHash : dummyHash);
        if (user == null || account == null || !validHash || !usablePassword || !matches
                || !user.isActive() || !userId.equals(account.getUserId())) {
            throw new InvalidCredentialsException();
        }
        return issueSession(userId, ip, userAgent);
    }

    // Server-side only: called after password or provider authentication succeeds.
    @Transactional
    public LoginResult issueSession(UUID userId, InetAddress ip, String userAgent) {
        com.opspilot.identity.user.entity.User user;
        // Coordinate session creation with refresh and logout-all.
        user = users.lockById(userId).orElseThrow(InvalidCredentialsException::new);
        if (!user.isActive()) throw new InvalidCredentialsException();
        String refreshToken = opaqueTokens.generate();
        Session session = new Session();
        session.setUserId(userId);
        session.setTokenHash(OpaqueTokens.hash(refreshToken));
        session.setFamilyId(UUID.randomUUID());
        session.setIpAddress(ip);
        session.setUserAgent(userAgent == null ? null : userAgent.codePoints().limit(512)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString());
        session.setExpiresAt(clock.instant().plusSeconds(properties.refreshTtl().toSeconds()));
        sessions.saveAndFlush(session);
        String accessToken = accessTokens.issue(userId, session.getFamilyId(), session.getExpiresAt());
        return new LoginResult(new LoginResponse(accessToken, "Bearer", properties.accessTtl().toSeconds(),
                new RegisterResponse(userId, user.getName(), user.getEmail(), user.isEmailVerified())), refreshToken);
    }
}
