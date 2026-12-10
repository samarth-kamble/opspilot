package com.opspilot.identity.session.service;

import java.net.InetAddress;
import java.time.*;
import java.util.*;
import com.opspilot.identity.auth.dto.*;
import com.opspilot.identity.auth.exception.*;
import com.opspilot.identity.auth.ratelimit.RefreshRateLimiter;
import com.opspilot.identity.auth.service.RefreshResult;
import com.opspilot.identity.auth.token.*;
import com.opspilot.identity.config.AuthProperties;
import com.opspilot.identity.session.dto.SessionResponse;
import com.opspilot.identity.session.exception.SessionNotFoundException;
import com.opspilot.identity.session.entity.Session;
import com.opspilot.identity.session.repository.SessionRepository;
import com.opspilot.identity.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SessionLifecycleService {
    private final SessionRepository sessions;
    private final UserRepository users;
    private final OpaqueTokens opaque;
    private final AccessTokens access;
    private final RefreshRateLimiter limiter;
    private final AuthProperties properties;
    private final Clock clock;
    private final com.opspilot.identity.organization.service.OrganizationContextService organizations;

    public SessionLifecycleService(SessionRepository sessions, UserRepository users, OpaqueTokens opaque,
            AccessTokens access, RefreshRateLimiter limiter, AuthProperties properties, Clock clock,
            com.opspilot.identity.organization.service.OrganizationContextService organizations) {
        this.organizations = organizations;
        this.sessions = sessions;
        this.users = users;
        this.opaque = opaque;
        this.access = access;
        this.limiter = limiter;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public RefreshResult refresh(String token, InetAddress ip, String userAgent) {
        limiter.check(token, ip.getHostAddress());
        if (token == null) throw new InvalidRefreshTokenException();
        String hash = OpaqueTokens.hash(token);
        // Read only the owner ID before acquiring the lock: do not cache a stale
        // Session entity while a concurrent rotation is committing.
        UUID owner = sessions.ownerOfToken(hash).orElseThrow(InvalidRefreshTokenException::new);
        var user = users.lockById(owner).orElseThrow(InvalidRefreshTokenException::new);
        Session previous = sessions.findByTokenHash(hash).orElseThrow(InvalidRefreshTokenException::new);
        Instant now = clock.instant();
        if (previous.getRotatedAt() != null || !user.isActive()) {
            sessions.revokeFamily(owner, previous.getFamilyId(), now);
            // This deliberate exception commits family revocation. Unexpected
            // persistence/signing failures still roll back the whole transaction.
            throw new InvalidRefreshTokenException();
        }
        long remaining = Duration.between(now, previous.getExpiresAt()).getSeconds();
        if (previous.getRevokedAt() != null || remaining < 1) throw new InvalidRefreshTokenException();
        var context = organizations.resolveForIssuance(owner, previous.getActiveOrganizationId());
        // A membership deletion may have cleared this row while we waited for
        // the organization lock. Never write a cached foreign key back.
        previous.setActiveOrganizationId(context == null ? null : context.organizationId());
        previous.setRotatedAt(now);
        previous.setRevokedAt(now);
        sessions.saveAndFlush(previous); // Release partial-unique-index slot first.
        String replacementToken = opaque.generate();
        Session replacement = new Session();
        replacement.setUserId(owner);
        replacement.setFamilyId(previous.getFamilyId());
        replacement.setActiveOrganizationId(previous.getActiveOrganizationId());
        replacement.setTokenHash(OpaqueTokens.hash(replacementToken));
        replacement.setExpiresAt(previous.getExpiresAt()); // Absolute deadline never slides.
        replacement.setIpAddress(ip);
        replacement.setUserAgent(userAgent == null ? null : userAgent.codePoints().limit(512)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString());
        sessions.saveAndFlush(replacement);
        String jwt = context == null ? access.issue(owner, replacement.getFamilyId(), replacement.getExpiresAt())
                : access.issue(owner, replacement.getFamilyId(), replacement.getExpiresAt(), context);
        return new RefreshResult(new LoginResponse(jwt, "Bearer", Math.min(properties.accessTtl().toSeconds(), remaining),
                new RegisterResponse(owner, user.getName(), user.getEmail(), user.isEmailVerified())),
                replacementToken, replacement.getExpiresAt());
    }

    @Transactional
    public void logout(String token) {
        if (token == null) return;
        String hash = OpaqueTokens.hash(token);
        var owner = sessions.ownerOfToken(hash);
        if (owner.isEmpty() || users.lockById(owner.get()).isEmpty()) return;
        sessions.findByTokenHash(hash).ifPresent(session ->
                sessions.revokeFamily(owner.get(), session.getFamilyId(), clock.instant()));
    }

    @Transactional
    public void logoutAll(UUID owner) {
        users.lockById(owner).orElseThrow(InvalidCredentialsException::new);
        sessions.revokeAll(owner, clock.instant());
    }

    @Transactional(readOnly = true)
    public List<SessionResponse> list(UUID owner) {
        return sessions.activeLogicalSessions(owner, clock.instant());
    }

    @Transactional
    public void revoke(UUID owner, UUID family) {
        users.lockById(owner).orElseThrow(InvalidCredentialsException::new);
        if (!sessions.existsByUserIdAndFamilyId(owner, family)) throw new SessionNotFoundException();
        sessions.revokeFamily(owner, family, clock.instant());
    }

    @Transactional(readOnly = true)
    public boolean isActive(UUID owner, UUID sid) {
        return sessions.hasActiveLogicalSession(owner, sid, clock.instant());
    }
    @Transactional(readOnly = true)
    public boolean acceptsContext(UUID owner, UUID sid, String org, String role) {
        return sessions.currentForJwt(owner, sid, clock.instant())
                .filter(s -> organizations.matches(owner, s.getActiveOrganizationId(), org, role)).isPresent();
    }
}
