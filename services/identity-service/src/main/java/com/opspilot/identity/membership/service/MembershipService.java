package com.opspilot.identity.membership.service;

import java.time.Clock;
import java.util.*;
import com.opspilot.identity.membership.dto.*;
import com.opspilot.identity.membership.entity.Membership;
import com.opspilot.identity.membership.enums.MembershipRole;
import com.opspilot.identity.membership.repository.MembershipRepository;
import com.opspilot.identity.organization.exception.OrganizationException;
import com.opspilot.identity.organization.service.OrganizationService;
import com.opspilot.identity.session.repository.SessionRepository;
import com.opspilot.identity.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class MembershipService {
    private final OrganizationService organizations;
    private final MembershipRepository memberships;
    private final SessionRepository sessions;
    private final UserRepository users;
    private final Clock clock;
    public MembershipService(OrganizationService organizations, MembershipRepository memberships,
            SessionRepository sessions, UserRepository users, Clock clock) {
        this.organizations = organizations; this.memberships = memberships;
        this.sessions = sessions; this.users = users; this.clock = clock;
    }
    @Transactional(readOnly = true)
    public List<MemberResponse> list(UUID user, UUID org) {
        organizations.requireMember(user, org, false);
        return memberships.members(org);
    }
    public MemberResponse update(UUID user, UUID org, UUID id, MembershipRole role) {
        Membership actor = organizations.requireMember(user, org, true);
        Membership target = target(org, id);
        authorizeChange(actor, target, role);
        if (role == MembershipRole.OWNER) throw OrganizationException.forbidden(); // Only ownership transfer grants OWNER.
        protectLastOwner(target);
        target.setRole(role);
        memberships.saveAndFlush(target);
        return response(target);
    }
    public void remove(UUID user, UUID org, UUID id) {
        Membership actor = organizations.requireMember(user, org, true);
        Membership target = target(org, id);
        authorizeChange(actor, target, null);
        protectLastOwner(target);
        sessions.clearOrganizationForUser(org, target.getUserId(), clock.instant());
        memberships.delete(target);
        memberships.flush();
    }
    public void transfer(UUID user, UUID org, UUID id) {
        Membership actor = organizations.requireMember(user, org, true);
        if (actor.getRole() != MembershipRole.OWNER) throw OrganizationException.forbidden();
        Membership target = target(org, id);
        if (actor.getId().equals(target.getId())) throw OrganizationException.conflict("Ownership target must be another member.");
        users.findById(target.getUserId()).filter(u -> u.isActive()).orElseThrow(OrganizationException::notFound);
        target.setRole(MembershipRole.OWNER);
        actor.setRole(MembershipRole.ADMIN);
        memberships.saveAllAndFlush(List.of(target, actor));
    }
    private void authorizeChange(Membership actor, Membership target, MembershipRole requested) {
        OrganizationService.requireAdministrator(actor);
        if (actor.getRole() == MembershipRole.ADMIN && (target.getRole() == MembershipRole.OWNER
                || target.getRole() == MembershipRole.ADMIN || requested == MembershipRole.OWNER || requested == MembershipRole.ADMIN))
            throw OrganizationException.forbidden();
    }
    private void protectLastOwner(Membership target) {
        if (target.getRole() == MembershipRole.OWNER
                && memberships.countByOrganizationIdAndRole(target.getOrganizationId(), MembershipRole.OWNER) <= 1)
            throw OrganizationException.conflict("The last OWNER cannot be removed or demoted.");
    }
    private Membership target(UUID org, UUID id) {
        return memberships.findByIdAndOrganizationId(id, org).orElseThrow(OrganizationException::notFound);
    }
    private MemberResponse response(Membership member) {
        var user = users.findById(member.getUserId()).orElseThrow(OrganizationException::notFound);
        return new MemberResponse(member.getId(), user.getId(), user.getName(), user.getEmail(), member.getRole(), user.isActive());
    }
}
