package com.opspilot.monitoring.healthtransition.repository;

import java.util.UUID;
import java.util.Optional;

import com.opspilot.monitoring.healthtransition.entity.HealthTransitionEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.repository.Repository;

public interface HealthTransitionEventRepository extends Repository<HealthTransitionEvent, UUID> {
    Optional<HealthTransitionEvent> findByExecutionId(UUID executionId);

    // Internal pending work across tenants.
    Slice<HealthTransitionEvent> findByProcessedAtIsNullOrderByEventSequence(Pageable page);

    Slice<HealthTransitionEvent> findByOrganizationIdAndServiceIdOrderByEventSequenceDesc(UUID organizationId, UUID serviceId, Pageable page);
}
