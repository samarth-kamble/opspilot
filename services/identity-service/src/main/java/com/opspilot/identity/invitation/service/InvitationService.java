package com.opspilot.identity.invitation.service;

import java.time.*;
import java.util.*;
import com.opspilot.identity.auth.exception.InvalidCredentialsException;
import com.opspilot.identity.auth.token.OpaqueTokens;
import com.opspilot.identity.config.InvitationProperties;
import com.opspilot.identity.exception.*;
import com.opspilot.identity.invitation.dto.*;
import com.opspilot.identity.invitation.entity.Invitation;
import com.opspilot.identity.invitation.enums.*;
import com.opspilot.identity.invitation.repository.InvitationRepository;
import com.opspilot.identity.membership.entity.Membership;
import com.opspilot.identity.membership.enums.MembershipRole;
import com.opspilot.identity.membership.repository.MembershipRepository;
import com.opspilot.identity.organization.entity.Organization;
import com.opspilot.identity.organization.repository.OrganizationRepository;
import com.opspilot.identity.organization.service.OrganizationService;
import com.opspilot.identity.user.entity.User;
import com.opspilot.identity.user.repository.UserRepository;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class InvitationService {
    private final InvitationRepository invitations;
    private final OrganizationService authorization;
    private final OrganizationRepository organizations;
    private final MembershipRepository memberships;
    private final UserRepository users;
    private final OpaqueTokens tokens;
    private final InvitationDelivery delivery;
    private final InvitationRateLimiter limiter;
    private final InvitationProperties properties;
    private final Clock clock;

    public InvitationService(InvitationRepository invitations, OrganizationService authorization,
            OrganizationRepository organizations, MembershipRepository memberships, UserRepository users,
            OpaqueTokens tokens, InvitationDelivery delivery, InvitationRateLimiter limiter,
            InvitationProperties properties, Clock clock) {
        this.invitations = invitations; this.authorization = authorization; this.organizations = organizations;
        this.memberships = memberships; this.users = users; this.tokens = tokens; this.delivery = delivery;
        this.limiter = limiter; this.properties = properties; this.clock = clock;
    }

    public InvitationResponse create(UUID actor, UUID org, CreateInvitationRequest request) {
        Membership member = authorization.requireMember(actor, org, true);
        requireRole(member, request.role());
        limiter.check(actor, org);
        requireNotMember(org, request.email());
        invitations.expirePending(org, request.email(), clock.instant());
        requireNoPending(org, request.email());
        Invitation invitation = new Invitation();
        invitation.setOrganizationId(org); invitation.setInviterId(actor);
        invitation.setEmail(request.email()); invitation.setRole(request.role());
        issue(invitation, organizations.findById(org).orElseThrow(InvitationException::notFound));
        return InvitationResponse.of(invitation, clock.instant());
    }

    @Transactional(readOnly = true)
    public InvitationPage list(UUID actor, UUID org, int page, int size) {
        Membership member = authorization.requireMember(actor, org, false);
        OrganizationService.requireAdministrator(member);
        var roles = member.getRole() == MembershipRole.OWNER ? List.of(InvitationRole.values())
                : List.of(InvitationRole.ENGINEER, InvitationRole.VIEWER);
        var slice = invitations.findByOrganizationIdAndRoleIn(org, roles,
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        Instant now = clock.instant();
        return new InvitationPage(slice.stream().map(i -> InvitationResponse.of(i, now)).toList(), page, size, slice.hasNext());
    }

    public InvitationResponse resend(UUID actor, UUID org, UUID id) {
        Membership member = authorization.requireMember(actor, org, true);
        Invitation invitation = invitations.findByIdAndOrganizationId(id, org).orElseThrow(InvitationException::notFound);
        requireRole(member, invitation.getRole());
        requireInviterAuthority(invitation);
        limiter.check(actor, org);
        if (invitation.getStatus() != InvitationStatus.PENDING && invitation.getStatus() != InvitationStatus.EXPIRED)
            throw InvitationException.conflict();
        requireNotMember(org, invitation.getEmail());
        invitations.expirePending(org, invitation.getEmail(), clock.instant());
        // A newer pending invitation may already have replaced this expired row.
        boolean anotherPending = invitations.existsByOrganizationIdAndEmailAndStatus(org, invitation.getEmail(), InvitationStatus.PENDING)
                && (invitation.getStatus() != InvitationStatus.PENDING || !invitation.getExpiresAt().isAfter(clock.instant()));
        if (anotherPending) throw InvitationException.conflict();
        issue(invitation, organizations.findById(org).orElseThrow(InvitationException::notFound));
        return InvitationResponse.of(invitation, clock.instant());
    }

    @Transactional(noRollbackFor = InvitationExpiredException.class)
    public void revoke(UUID actor, UUID org, UUID id) {
        Membership member = authorization.requireMember(actor, org, true);
        Invitation invitation = invitations.findByIdAndOrganizationId(id, org).orElseThrow(InvitationException::notFound);
        requireRole(member, invitation.getRole());
        if (invitation.getStatus() == InvitationStatus.REVOKED) return;
        requirePending(invitation);
        invitation.setStatus(InvitationStatus.REVOKED);
    }

    @Transactional(noRollbackFor = InvitationExpiredException.class)
    public AcceptedInvitationResponse accept(UUID actor, String token) {
        User user = verifiedUser(actor);
        Invitation invitation = ownedToken(user, token);
        requirePending(invitation);
        requireInviterAuthority(invitation);
        if (memberships.findByUserIdAndOrganizationId(actor, invitation.getOrganizationId()).isPresent())
            throw InvitationException.conflict();
        Membership membership = new Membership();
        membership.setUserId(actor); membership.setOrganizationId(invitation.getOrganizationId());
        membership.setRole(MembershipRole.valueOf(invitation.getRole().name()));
        memberships.saveAndFlush(membership);
        invitation.setStatus(InvitationStatus.ACCEPTED);
        invitation.setAcceptedAt(clock.instant());
        invitations.saveAndFlush(invitation);
        return new AcceptedInvitationResponse(invitation.getOrganizationId(), membership.getId(), invitation.getRole());
    }

    @Transactional(noRollbackFor = InvitationExpiredException.class)
    public void reject(UUID actor, String token) {
        Invitation invitation = ownedToken(verifiedUser(actor), token);
        requirePending(invitation);
        invitation.setStatus(InvitationStatus.REJECTED);
    }

    private User verifiedUser(UUID actor) {
        User user = users.lockById(actor).filter(u -> u.isActive()).orElseThrow(InvalidCredentialsException::new);
        if (!user.isEmailVerified()) throw new InvitationException(org.springframework.http.HttpStatus.FORBIDDEN,
                "Verified email ownership is required.");
        return user;
    }
    private Invitation ownedToken(User user, String token) {
        String hash = OpaqueTokens.hash(token);
        UUID org = invitations.organizationForToken(hash).orElseThrow(InvitationException::invalid);
        organizations.lockById(org).filter(o -> o.isActive()).orElseThrow(InvitationException::notFound);
        Invitation invitation = invitations.findByTokenHash(hash).orElseThrow(InvitationException::invalid);
        if (!user.getEmail().equals(invitation.getEmail())) throw InvitationException.forbidden();
        return invitation;
    }
    private void requireInviterAuthority(Invitation invitation) {
        users.findById(invitation.getInviterId()).filter(u -> u.isActive()).orElseThrow(InvitationException::forbidden);
        Membership inviter = memberships.findByUserIdAndOrganizationId(invitation.getInviterId(), invitation.getOrganizationId())
                .orElseThrow(InvitationException::forbidden);
        requireRole(inviter, invitation.getRole());
    }
    private void requireRole(Membership member, InvitationRole requested) {
        if (member.getRole() != MembershipRole.OWNER
                && (member.getRole() != MembershipRole.ADMIN || requested == InvitationRole.ADMIN))
            throw InvitationException.forbidden();
    }
    private void requireNotMember(UUID org, String email) {
        if (users.findByEmail(email).filter(u -> memberships.findByUserIdAndOrganizationId(u.getId(), org).isPresent()).isPresent())
            throw InvitationException.conflict();
    }
    private void requireNoPending(UUID org, String email) {
        if (invitations.existsByOrganizationIdAndEmailAndStatus(org, email, InvitationStatus.PENDING))
            throw InvitationException.conflict();
    }
    private void requirePending(Invitation invitation) {
        if (invitation.getStatus() != InvitationStatus.PENDING) throw InvitationException.conflict();
        if (!invitation.getExpiresAt().isAfter(clock.instant())) {
            invitation.setStatus(InvitationStatus.EXPIRED);
            throw new InvitationExpiredException(); // Commit only this deliberate expiry transition.
        }
    }
    private void issue(Invitation invitation, Organization organization) {
        String token = tokens.generate();
        invitation.setTokenHash(OpaqueTokens.hash(token));
        invitation.setStatus(InvitationStatus.PENDING);
        invitation.setExpiresAt(clock.instant().plus(properties.ttl()));
        invitations.saveAndFlush(invitation);
        // This milestone's default adapter fails closed. Tests supply a capturing
        // adapter. Real asynchronous email needs a reviewed reliable delivery design.
        delivery.deliver(invitation.getId(), invitation.getEmail(), organization.getName(), token, invitation.getExpiresAt());
    }
}
