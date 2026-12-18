package com.opspilot.monitoring.alert.repository;

import java.util.UUID;
import java.util.Optional;

import com.opspilot.monitoring.alert.entity.Alert;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface AlertRepository extends Repository<Alert, UUID> {
    @Query("select a from Alert a where a.organizationId = :organizationId and a.fingerprint = :fingerprint and a.status = FIRING")
    Optional<Alert> findFiring(UUID organizationId, String fingerprint);

    Slice<Alert> findByOrganizationIdAndServiceIdOrderByFirstSeenAtDescIdDesc(UUID organizationId, UUID serviceId, Pageable page);
}
