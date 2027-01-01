package com.opspilot.agent.investigation;

import java.util.List;
import java.util.UUID;

import org.springframework.data.repository.Repository;

public interface InvestigationEvidenceRepository extends Repository<InvestigationEvidence, UUID> {

    List<InvestigationEvidence> findTop100ByOrganizationIdAndInvestigationIdOrderByCapturedAtAscIdAsc(
            UUID organizationId, UUID investigationId);
}
