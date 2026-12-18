package com.opspilot.monitoring.alert.repository;

import java.util.UUID;

import com.opspilot.monitoring.alert.entity.AlertOccurrence;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.repository.Repository;

public interface AlertOccurrenceRepository extends Repository<AlertOccurrence, UUID> {
    Slice<AlertOccurrence> findByOrganizationIdAndAlertIdOrderByObservedAtDescIdDesc(UUID organizationId, UUID alertId, Pageable page);
}
