package com.opspilot.incident.timeline.repository;

import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.opspilot.incident.timeline.entity.TimelineEntry;

@Repository
public class TimelineEntryRepository {
    private final EntityManager database;

    public TimelineEntryRepository(EntityManager database) {
        this.database = database;
    }

    @Transactional
    public void append(TimelineEntry entry) {
        database.persist(entry);
    }

    public List<TimelineEntry> list(UUID organizationId, UUID incidentId, int offset, int limit) {
        return page(organizationId, incidentId, offset, limit, false);
    }

    public List<TimelineEntry> page(UUID organizationId, UUID incidentId, int offset, int limit, boolean lookAhead) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid page");
        return database.createQuery("""
                select e from TimelineEntry e
                where e.organizationId = :organization and e.incidentId = :incident
                order by e.occurredAt, e.id
                """, TimelineEntry.class)
                .setParameter("organization", organizationId)
                .setParameter("incident", incidentId)
                .setFirstResult(offset)
                .setMaxResults(lookAhead ? limit + 1 : limit)
                .getResultList();
    }
}
