package com.opspilot.monitoring.healthcheck.repository;

import java.util.List;
import java.util.UUID;
import java.time.Instant;

import com.opspilot.monitoring.healthcheck.entity.HealthCheckResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;

public interface HealthCheckResultRepository extends JpaRepository<HealthCheckResult, UUID> {
    boolean existsByExecutionId(UUID executionId);

    List<HealthCheckResult> findTop100ByOrganizationIdAndServiceIdOrderByCheckedAtDescIdDesc(
            UUID organizationId, UUID serviceId);

    Slice<HealthCheckResult> findByOrganizationIdAndServiceIdAndCheckedAtBetweenOrderByCheckedAtDescIdDesc(
            UUID organizationId, UUID serviceId, Instant from, Instant to, Pageable pageable);
}
