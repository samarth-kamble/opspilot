package com.opspilot.incident.incident.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import com.opspilot.incident.incident.entity.Incident;

@Repository
public class IncidentRepository {
    private final EntityManager database;

    public IncidentRepository(EntityManager database) {
        this.database = database;
    }

    @Transactional
    public void insert(Incident entry) {
        database.persist(entry);
    }

    public List<Incident> list(UUID organizationId, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("Expected nonnegative offset and limit between 1 and 100");
        }
        return database.createQuery("""
                select e from Incident e
                where e.organizationId = :organization
                order by e.openedAt desc, e.id desc
                """, Incident.class)
                .setParameter("organization", organizationId)
                .setFirstResult(offset)
                .setMaxResults(limit)
                .getResultList();
    }

    public Optional<Incident> find(UUID organizationId, UUID id) {
        return lookup(organizationId, id).getResultList().stream().findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Incident> lock(UUID organizationId, UUID id) {
        return lookup(organizationId, id).setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList().stream().findFirst();
    }

    private TypedQuery<Incident> lookup(UUID organizationId, UUID id) {
        return database.createQuery("""
                select i from Incident i where i.organizationId = :organization and i.id = :id
                """, Incident.class)
                .setParameter("organization", organizationId)
                .setParameter("id", id);
    }
}
