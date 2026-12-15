package com.opspilot.monitoring.service.repository;

import java.util.Optional;
import java.util.UUID;

import com.opspilot.monitoring.service.entity.MonitoredService;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MonitoredServiceRepository extends JpaRepository<MonitoredService, UUID>, JpaSpecificationExecutor<MonitoredService> {
    Optional<MonitoredService> findByOrganizationIdAndId(UUID organizationId, UUID id);

    @Query("select s from MonitoredService s where s.organizationId = :organizationId and lower(s.slug) = lower(:slug)")
    Optional<MonitoredService> findByOrganizationIdAndSlugIgnoreCase(
            @Param("organizationId") UUID organizationId, @Param("slug") String slug);

    Slice<MonitoredService> findByOrganizationIdOrderByIdAsc(UUID organizationId, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from MonitoredService s where s.organizationId = :organizationId and s.id = :id")
    Optional<MonitoredService> lockByTenantAndId(@Param("organizationId") UUID organizationId, @Param("id") UUID id);
}
