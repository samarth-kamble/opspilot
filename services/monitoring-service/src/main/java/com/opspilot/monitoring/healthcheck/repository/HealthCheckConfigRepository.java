package com.opspilot.monitoring.healthcheck.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.opspilot.monitoring.healthcheck.entity.HealthCheckConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HealthCheckConfigRepository extends JpaRepository<HealthCheckConfig, UUID> {
    Optional<HealthCheckConfig> findByOrganizationIdAndServiceId(UUID organizationId, UUID serviceId);

    // Internal discovery across tenants. Reading a batch does not claim rows.
    List<HealthCheckConfig> findTop100ByEnabledTrueAndNextCheckAtLessThanEqualOrderByNextCheckAtAscIdAsc(Instant cutoff);
}
