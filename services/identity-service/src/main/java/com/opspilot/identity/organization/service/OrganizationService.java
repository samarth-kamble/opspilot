package com.opspilot.identity.organization.service;

import java.time.*;
import java.util.*;
import com.opspilot.identity.organization.dto.*;
import com.opspilot.identity.organization.entity.Organization;
import com.opspilot.identity.organization.exception.OrganizationException;
import com.opspilot.identity.organization.repository.OrganizationRepository;
import com.opspilot.identity.membership.entity.Membership;
import com.opspilot.identity.membership.enums.MembershipRole;
import com.opspilot.identity.membership.repository.MembershipRepository;
import com.opspilot.identity.session.repository.SessionRepository;
import com.opspilot.identity.user.repository.UserRepository;
import com.opspilot.identity.auth.dto.*;
import com.opspilot.identity.auth.exception.InvalidCredentialsException;
import com.opspilot.identity.auth.token.AccessTokens;
import com.opspilot.identity.config.AuthProperties;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class OrganizationService {
    private final OrganizationRepository organizations;
    private final MembershipRepository memberships;
    private final SessionRepository sessions;
    private final UserRepository users;
    private final AccessTokens access;
    private final AuthProperties properties;
    private final Clock clock;

    public OrganizationService(OrganizationRepository organizations, MembershipRepository memberships,
            SessionRepository sessions, UserRepository users, AccessTokens access, AuthProperties properties, Clock clock) {
        this.organizations = organizations; this.memberships = memberships; this.sessions = sessions;
        this.users = users; this.access = access; this.properties = properties; this.clock = clock;
    }

    public OrganizationResponse create(UUID user, CreateOrganizationRequest request) {
        users.lockById(user).filter(u -> u.isActive()).orElseThrow(InvalidCredentialsException::new);
        if (organizations.existsBySlugIgnoreCase(request.slug())) throw duplicateSlug();
        Organization organization = new Organization();
        organization.setName(request.name()); organization.setSlug(request.slug());
        organization.setLogo(emptyToNull(request.logo())); organization.setMetadata(request.metadata());
        save(organization);
        Membership owner = new Membership();
        owner.setUserId(user); owner.setOrganizationId(organization.getId()); owner.setRole(MembershipRole.OWNER);
        memberships.saveAndFlush(owner);
        return OrganizationResponse.of(organization, owner.getRole());
    }

    @Transactional(readOnly = true)
    public List<OrganizationResponse> list(UUID user) {
        return organizations.accessibleTo(user).stream().map(o -> OrganizationResponse.of(o,
                memberships.findByUserIdAndOrganizationId(user, o.getId()).orElseThrow(OrganizationException::notFound).getRole())).toList();
    }

    @Transactional(readOnly = true)
    public OrganizationResponse get(UUID user, UUID id) {
        Membership membership = requireMember(user, id, false);
        return OrganizationResponse.of(organizations.findById(id).orElseThrow(OrganizationException::notFound), membership.getRole());
    }

    public OrganizationResponse update(UUID user, UUID id, UpdateOrganizationRequest request) {
        Membership actor = requireMember(user, id, true);
        requireAdministrator(actor);
        Organization organization = organizations.findById(id).orElseThrow(OrganizationException::notFound);
        if (request.name() != null) organization.setName(request.name());
        if (request.slug() != null) organization.setSlug(request.slug());
        if (request.logo() != null) organization.setLogo(emptyToNull(request.logo()));
        if (request.metadata() != null) organization.setMetadata(request.metadata());
        save(organization);
        return OrganizationResponse.of(organization, actor.getRole());
    }

    public void deactivate(UUID user, UUID id) {
        Membership actor = requireMember(user, id, true);
        if (actor.getRole() != MembershipRole.OWNER) throw OrganizationException.forbidden();
        // Clear all historical references, not only the currently usable token.
        sessions.clearOrganization(id, clock.instant());
        Organization organization = organizations.findById(id).orElseThrow(OrganizationException::notFound);
        organization.setActive(false);
    }

    public LoginResponse activate(UUID user, UUID sid, UUID id) {
        var owner = users.lockById(user).filter(u -> u.isActive()).orElseThrow(InvalidCredentialsException::new);
        Membership membership = requireMember(user, id, true);
        var session = sessions.currentForJwt(user, sid, clock.instant()).orElseThrow(InvalidCredentialsException::new);
        session.setActiveOrganizationId(id);
        sessions.saveAndFlush(session);
        String jwt = access.issue(user, session.getFamilyId(), session.getExpiresAt(), new OrganizationContext(id, membership.getRole()));
        long remaining = Duration.between(clock.instant(), session.getExpiresAt()).getSeconds();
        return new LoginResponse(jwt, "Bearer", Math.min(properties.accessTtl().toSeconds(), remaining),
                new RegisterResponse(user, owner.getName(), owner.getEmail(), owner.isEmailVerified()));
    }

    // Mutations acquire this organization lock before reading authorization or ownership.
    // They never acquire a user lock afterwards; activation/refresh lock user first.
    public Membership requireMember(UUID user, UUID id, boolean lock) {
        var organization = lock ? organizations.lockById(id) : organizations.findById(id);
        organization.filter(o -> o.isActive()).orElseThrow(OrganizationException::notFound);
        return memberships.findByUserIdAndOrganizationId(user, id).orElseThrow(OrganizationException::notFound);
    }
    public static void requireAdministrator(Membership actor) {
        if (actor.getRole() != MembershipRole.OWNER && actor.getRole() != MembershipRole.ADMIN)
            throw OrganizationException.forbidden();
    }
    private void save(Organization organization) {
        try { organizations.saveAndFlush(organization); }
        catch (DataIntegrityViolationException failure) {
            if (failure.getCause() instanceof org.hibernate.exception.ConstraintViolationException violation
                    && ("organizations_slug_key".equals(violation.getConstraintName())
                    || "organizations_slug_case_insensitive".equals(violation.getConstraintName())))
                throw duplicateSlug();
            throw failure;
        }
    }
    private static OrganizationException duplicateSlug() { return OrganizationException.conflict("Organization slug is already in use."); }
    private static String emptyToNull(String text) { return text == null || text.isEmpty() ? null : text; }
}
