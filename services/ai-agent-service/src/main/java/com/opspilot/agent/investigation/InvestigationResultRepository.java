package com.opspilot.agent.investigation;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.repository.Repository;

public interface InvestigationResultRepository extends Repository<InvestigationResult, UUID> {

    Optional<InvestigationResult> findByOrganizationIdAndInvestigationId(UUID organizationId, UUID investigationId);
}
