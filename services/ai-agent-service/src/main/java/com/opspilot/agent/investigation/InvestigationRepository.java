package com.opspilot.agent.investigation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

public interface InvestigationRepository extends Repository<Investigation, UUID> {

    Optional<Investigation> findByOrganizationIdAndId(UUID organizationId, UUID id);

    List<Investigation> findTop100ByOrganizationIdAndIncidentIdOrderByCreatedAtDescIdDesc(
            UUID organizationId, UUID incidentId);

    List<Investigation> findTop100ByOrganizationIdAndStatusOrderByCreatedAtDescIdDesc(
            UUID organizationId, InvestigationStatus status);
}
