package com.opspilot.identity.membership.repository;

import com.opspilot.identity.membership.entity.Membership;
import com.opspilot.identity.membership.enums.MembershipRole;
import com.opspilot.identity.membership.dto.MemberResponse;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;
import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MembershipRepository extends JpaRepository<Membership, UUID> {
    @Query("""
            select count(m) > 0 from Membership m, User u
            where m.userId = u.id and m.organizationId = :org and u.id = :userId
            and u.active = true and m.role in (OWNER, ADMIN, ENGINEER)
            """)
    boolean eligibleAssignee(@Param("org") UUID org, @Param("userId") UUID userId);

    Optional<Membership> findByUserIdAndOrganizationId(UUID userId, UUID organizationId);
    List<Membership> findAllByUserId(UUID userId);
    Optional<Membership> findByIdAndOrganizationId(UUID id, UUID organizationId);
    long countByOrganizationIdAndRole(UUID organizationId, MembershipRole role);

    @Query("""
            select new com.opspilot.identity.membership.dto.MemberResponse(m.id, u.id, u.name, u.email, m.role, u.active)
            from Membership m, User u where m.userId = u.id and m.organizationId = :org order by m.createdAt, m.id
            """)
    List<MemberResponse> members(
            @Param("org") UUID org);
}
