package com.opspilot.identity.membership.repository;

import com.opspilot.identity.membership.entity.Membership;

import java.util.UUID;
import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MembershipRepository extends JpaRepository<Membership, UUID> {
    Optional<Membership> findByUserIdAndOrganizationId(UUID userId, UUID organizationId);
    List<Membership> findAllByUserId(UUID userId);
}
