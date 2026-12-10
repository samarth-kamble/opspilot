package com.opspilot.identity.organization.service;

import java.util.UUID;
import com.opspilot.identity.membership.repository.MembershipRepository;
import com.opspilot.identity.organization.repository.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class OrganizationContextService {
    private final OrganizationRepository organizations;
    private final MembershipRepository memberships;
    public OrganizationContextService(OrganizationRepository organizations, MembershipRepository memberships) {
        this.organizations = organizations;
        this.memberships = memberships;
    }
    // Call after acquiring the user lock, before writing any session rows.
    @Transactional(propagation = Propagation.MANDATORY)
    public OrganizationContext resolveForIssuance(UUID user, UUID org) {
        if (org == null) return null;
        var organization = organizations.lockById(org);
        if (organization.isEmpty() || !organization.get().isActive()) return null;
        return memberships.findByUserIdAndOrganizationId(user, org)
                .map(m -> new OrganizationContext(org, m.getRole())).orElse(null);
    }
    public boolean matches(UUID user, UUID org, String claimedOrg, String claimedRole) {
        if (org == null) return claimedOrg == null && claimedRole == null;
        if (!org.toString().equals(claimedOrg)) return false;
        return organizations.findById(org).filter(o -> o.isActive()).isPresent()
                && memberships.findByUserIdAndOrganizationId(user, org)
                .filter(m -> m.getRole().name().equals(claimedRole)).isPresent();
    }
}
