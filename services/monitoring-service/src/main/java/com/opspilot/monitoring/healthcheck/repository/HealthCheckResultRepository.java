package com.opspilot.monitoring.healthcheck.repository;

import java.util.List;
import java.util.UUID;

import com.opspilot.monitoring.healthcheck.entity.HealthCheckResult;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HealthCheckResultRepository extends JpaRepository<HealthCheckResult, UUID> {
    List<HealthCheckResult> findTop100ByOrganizationIdAndServiceIdOrderByCheckedAtDescIdDesc(
            UUID organizationId, UUID serviceId);
}
