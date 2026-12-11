package com.opspilot.identity.invitation.repository;

import java.time.Instant;
import java.util.*;
import com.opspilot.identity.invitation.entity.Invitation;
import com.opspilot.identity.invitation.enums.*;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface InvitationRepository extends JpaRepository<Invitation, UUID> {
    Optional<Invitation> findByIdAndOrganizationId(UUID id, UUID organizationId);
    Optional<Invitation> findByTokenHash(String hash);
    boolean existsByOrganizationIdAndEmailAndStatus(UUID org, String email, InvitationStatus status);
    Slice<Invitation> findByOrganizationIdAndRoleIn(UUID org, Collection<InvitationRole> roles, Pageable pageable);

    // Scalar lookup avoids caching an entity before waiting for its organization lock.
    @Query("select i.organizationId from Invitation i where i.tokenHash = :hash")
    Optional<UUID> organizationForToken(@Param("hash") String hash);

    @Modifying(flushAutomatically = true)
    @Query("update Invitation i set i.status = com.opspilot.identity.invitation.enums.InvitationStatus.EXPIRED, i.updatedAt = :now where i.organizationId = :org and i.email = :email and i.status = com.opspilot.identity.invitation.enums.InvitationStatus.PENDING and i.expiresAt <= :now")
    int expirePending(@Param("org") UUID org, @Param("email") String email, @Param("now") Instant now);
}
