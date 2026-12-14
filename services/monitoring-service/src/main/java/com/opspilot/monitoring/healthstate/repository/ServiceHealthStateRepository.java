package com.opspilot.monitoring.healthstate.repository;

import java.util.Optional;
import java.util.UUID;

import com.opspilot.monitoring.healthstate.entity.ServiceHealthState;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ServiceHealthStateRepository extends JpaRepository<ServiceHealthState, UUID> {
    Optional<ServiceHealthState> findByOrganizationIdAndServiceId(UUID organizationId, UUID serviceId);
}
