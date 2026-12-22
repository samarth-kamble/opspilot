package com.opspilot.incident.alert.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.opspilot.incident.alert.entity.IncidentAlert;

@Repository
public class IncidentAlertRepository {
    private final EntityManager database;

    public IncidentAlertRepository(EntityManager database) {
        this.database = database;
    }

    @Transactional
    public void insert(IncidentAlert entry) {
        database.persist(entry);
    }

    public List<IncidentAlert> list(UUID organizationId, UUID incidentId, int offset, int limit) {
        return page(organizationId, incidentId, offset, limit, false);
    }

    public List<IncidentAlert> page(UUID organizationId, UUID incidentId, int offset, int limit, boolean lookAhead) {
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Expected nonnegative offset and limit between 1 and 100");
        }
        return database.createQuery("""
                select e from IncidentAlert e
                where e.organizationId = :organization and e.incidentId = :incident
                order by e.linkedAt, e.id
                """, IncidentAlert.class)
                .setParameter("organization", organizationId)
                .setParameter("incident", incidentId)
                .setFirstResult(offset)
                .setMaxResults(lookAhead ? limit + 1 : limit)
                .getResultList();
    }

    public Optional<IncidentAlert> findByAlert(UUID organizationId, UUID alertId) {
        return database.createQuery("""
                select a from IncidentAlert a where a.organizationId = :organization and a.alertId = :alert
                """, IncidentAlert.class)
                .setParameter("organization", organizationId)
                .setParameter("alert", alertId)
                .getResultList().stream().findFirst();
    }
}
