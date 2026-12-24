# 0028. Monitoring transactional outbox (OP-10.1)

## Decision

ADRs 0019, 0020 and 0022 establish the durable service-local source stream and
alert projection. Writing a broker message before a database commit can expose
an episode that rolls back. Publishing after commit can lose the message if the
process stops between writes. Monitoring therefore records the integration
event in its own PostgreSQL database inside the transaction that changes the
episode. This checkpoint ends at durable capture. No broker or relay is needed.

## Version 1 contract

The internal JSON envelope uses the application's Jackson conventions. UUIDs
are strings, enums use their names and instants use UTC ISO 8601 timestamps.

| Field | Meaning |
| --- | --- |
| eventId | Generated UUID retained across future delivery attempts |
| eventType | ALERT_OPENED or ALERT_RESOLVED |
| schemaVersion | Integer 1 |
| organizationId | Tenant from the stored episode |
| aggregateType | ALERT |
| aggregateId | Episode UUID, independent of the recurring condition fingerprint |
| occurredAt | Stored firstSeenAt for opening or resolvedAt for closure |
| payload | Typed snapshot below |

Both payloads contain alertId (equal to aggregateId), serviceId, severity,
source and firstSeenAt. Severity is CRITICAL, HIGH, MEDIUM, LOW or INFO.
Source is HEALTH_CHECK or EXTERNAL_WEBHOOK.

* ALERT_OPENED adds title (the bounded alert title) and openingType
  (SERVICE_DOWN, RECONCILED_DOWN or EXTERNAL_FIRING). A future trusted adapter
  can map this directly to Incident's AlertOpening under ADR 0026. A delayed
  opening is historical evidence. Incident owns its severity mapping.
* ALERT_RESOLVED adds lastSeenAt, resolvedAt and resolutionReason. Only
  SERVICE_RECOVERED indicates verified target recovery. MONITORING_PAUSED,
  MONITORING_RECONFIGURED, SERVICE_DEACTIVATED and INTEGRATION_DISABLED
  retire an episode administratively. STATE_RECONCILED records a discovered
  mismatch. EXTERNAL_RESOLVED reports the producer's decision. Future consumers
  can record this evidence without automatically resolving an incident.

The application reads persisted values at the transition, including corrected
bootstrap recovery times and external receipt times. Original observations and
producer timestamps remain in evidence. The opening snapshot survives later
title, severity, acknowledgement and occurrence changes. Treat the bounded
title as untrusted operational text. Producers must keep secrets out of titles.
No description, raw request, condition key, user identity, headers or
credentials are copied. Keep payloads out of logs and public interfaces.
Dispatch by eventType and schemaVersion. Incompatible changes require a new
version, migration and readers that retain support for pending older versions.

## Storage and transaction boundaries

Flyway V8 adds alert_outbox. Envelope metadata lives in typed columns and
payload is JSONB. The tenant, service and episode key references alerts with
restricted deletion. JSON identifiers must agree with the row. The primary
key is event_id. Uniqueness on organization_id, aggregate_id and event_type
allows one opening and one closure even across retries or schema versions.
A later outage gets its own UUID. A targeted insert conflict preserves the
original event ID and snapshot. A trigger rejects changes to envelope fields,
service ownership and creation time.

The existing service lock and TransactionTemplate still serialize projection.
Capture requires an existing transaction. Internal projection, reconciliation
and external processing call it only on creation or resolution. Extensions,
acknowledgements, stale deliveries and no-ops emit nothing. A resolution and a
replacement opening can share one transaction. External retirement keeps
the existing 25-episode batch boundary. Each committed batch includes its
events and evidence, while the coordinator stays pending until completion.

An insertion, serialization, evidence or source-marker failure rolls back the
entire current projection transaction. The existing processor records retry
metadata after rollback. Reconciliation can rediscover a rolled-back mismatch.
The original durable input remains separate from outbox publication attempts.
No asynchronous or after-commit capture is used.

V8 does not scan or backfill existing episodes. A previously opened alert
can produce a resolution without a corresponding outbox opening. Pending
sources projected by the new code produce events normally. Drain old projection
workers before cutover so old binaries cannot commit uncaptured transitions.

## Retrieval and future delivery

Rows start PENDING with zero attempts and a database-clock eligibility time.
Only PUBLISHED rows have published_at. Optional failure_category holds a
bounded machine code for failed attempts, never exception text. The partial
pending index matches next_attempt_at, created_at and event_id. Internal
retrieval returns 1–100 requested rows across tenants, due by statement time,
with event_id breaking ties. Reads neither reserve nor publish rows. Scheduling
order, occurrence time and sequence allocation cannot establish global commit
order. Future delivery must address per-episode ordering explicitly.

A future relay may crash between broker acknowledgement and marking a row
published. Plan for at-least-once delivery using the stable eventId and
idempotent consumers. Claiming, delivery retries, broker integration and
consumer processing remain deferred. There is no pruning yet. Monitor table
growth and define a published-row retention window covering replay and audit
needs before removing rows or referenced alerts. Preserve unpublished rows
and account for the loss of logical uniqueness history when pruning.
