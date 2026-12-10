package com.opspilot.identity.organization.repository;

import java.util.*;
import com.opspilot.identity.organization.entity.Organization;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface OrganizationRepository extends JpaRepository<Organization, UUID> {
    Optional<Organization> findBySlug(String slug);
    boolean existsBySlugIgnoreCase(String slug);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Organization o where o.id = :id")
    Optional<Organization> lockById(@Param("id") UUID id);

    @Query("select o from Organization o, Membership m where m.organizationId = o.id and m.userId = :user and o.active = true order by o.createdAt, o.id")
    List<Organization> accessibleTo(@Param("user") UUID user);
}
