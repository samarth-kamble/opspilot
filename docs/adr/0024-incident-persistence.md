# 0024. Incident persistence (OP-08.1)

Incident Service on port 8083 owns opspilot_incident on the existing PostgreSQL
server. Its dedicated login runs Flyway V1. Hibernate validates the schema,
uses UTC and disables open-in-view. All times are timestamptz mapped to Instant.
The service has no Identity or Monitoring datasource.

## Local setup

From the repository root with Compose PostgreSQL running, set a unique password
in the ignored .env file. For the local unquoted hex password use

```sh
export INCIDENT_DB_USER=opspilot_incident_app
export INCIDENT_DB_PASSWORD="$(sed -n 's/^INCIDENT_DB_PASSWORD=//p' .env)"
export INCIDENT_DB_URL=jdbc:postgresql://localhost:5432/opspilot_incident
sh infrastructure/docker/postgres/provision-incident.sh
./mvnw -B -ntp -pl services/incident-service -am clean verify
java -Xmx384m -jar services/incident-service/target/incident-service-0.0.1-SNAPSHOT.jar
```

Provisioning reapplies the supplied password and grants without dropping data.
It refuses a conflicting database owner or administrative/shared database owner.
The build provisions disposable PostgreSQL 17. Local application startup applies
migrations to the configured database. Check http://localhost:8083/actuator/health.

## Data and transaction boundaries

An alert records an abnormal condition. An incident requires coordinated response
or investigation. Acknowledgement assigns nobody, and recovery never resolves an
incident automatically. Incident severity is independent. Coincidence establishes
no root cause. Keep AI explanations as hypotheses pending evidence.

* incidents has a UUID key and a unique organization/id pair. Titles require
  1–200 characters including a non-whitespace character. Description, resolution
  summary and root cause each allow 4,000 characters. Assignee and creator are
  optional. MANUAL and ALERT_CORRELATION describe origin. Severity is CRITICAL,
  HIGH, MEDIUM or LOW.
* OPEN starts at opened_at. INVESTIGATING and MITIGATED require their current
  timestamp. Only RESOLVED has a required resolution timestamp. Earlier stages
  may be skipped. Recorded times are nondecreasing and future stages stay null.
  The database checks snapshots. Transition authorization is deferred.
* incident_alerts and incident_timeline use composite organization/incident
  foreign keys. Many alert episodes may link to one incident. Unique
  (organization_id, alert_id) prevents duplicate and competing links at commit.
  Organization, service, alert and user IDs are logical references. Future
  association code must verify upstream ownership and episode/service identity.
* Timeline entries are immutable through JPA and append-only through the repository.
  Creation, status, severity, assignment, unassignment, alert link, note and
  resolution events preserve occurrence and insertion times. USER requires a UUID,
  SYSTEM forbids one. Messages require nonblank text up to 2,000 characters.
  Database owners can still modify history directly.
* Scope reads and locks by organization. List pages contain 1–100 requested rows
  ordered by opening time descending or link/event time ascending with UUID ties.
  Tenant indexes also support status, severity and assignee filters.
* Use the incident version for optimistic conflicts. Future lifecycle commands
  must take the tenant-scoped write lock in an outer transaction and append the
  timeline entry in that same transaction. Roll back the whole command on failure.

No public operations or automatic creation are enabled. ADR 0023 reserves
durable episode events, outbox delivery and idempotent consumption for later work.
