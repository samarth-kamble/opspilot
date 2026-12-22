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

    public List<Incident> search(UUID organizationId, IncidentFilter filter, int offset, int size) {
        if (offset < 0 || size < 1 || size > 100) throw new IllegalArgumentException("Invalid page");
        var cb = database.getCriteriaBuilder();
        var query = cb.createQuery(Incident.class);
        var row = query.from(Incident.class);
        var where = new java.util.ArrayList<jakarta.persistence.criteria.Predicate>();
        where.add(cb.equal(row.get("organizationId"), organizationId));
        if (filter.status() != null) where.add(cb.equal(row.get("status"), filter.status()));
        if (filter.severity() != null) where.add(cb.equal(row.get("severity"), filter.severity()));
        if (filter.source() != null) where.add(cb.equal(row.get("source"), filter.source()));
        if (filter.assignedTo() != null) where.add(cb.equal(row.get("assignedTo"), filter.assignedTo()));
        if (filter.openedFrom() != null) where.add(cb.greaterThanOrEqualTo(row.get("openedAt"), filter.openedFrom()));
        if (filter.openedTo() != null) where.add(cb.lessThan(row.get("openedAt"), filter.openedTo()));
        if (filter.search() != null) {
            var term = cb.lower(cb.literal(filter.search().strip()));
            where.add(cb.or(cb.gt(cb.locate(cb.lower(row.get("title")), term), 0),
                    cb.gt(cb.locate(cb.lower(row.get("description")), term), 0)));
        }
        query.where(where).orderBy(cb.desc(row.get("openedAt")), cb.desc(row.get("id")));
        return database.createQuery(query).setFirstResult(offset).setMaxResults(size + 1).getResultList();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Incident> lockActiveCorrelation(UUID organizationId, UUID serviceId) {
        return database.createQuery("""
                select i from Incident i
                where i.organizationId = :org and i.correlationServiceId = :service
                  and i.source = ALERT_CORRELATION and i.status <> RESOLVED
                """, Incident.class)
                .setParameter("org", organizationId)
                .setParameter("service", serviceId)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .setMaxResults(1)
                .getResultList().stream().findFirst();
    }
}
