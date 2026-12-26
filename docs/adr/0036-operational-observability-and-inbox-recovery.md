# ADR 0036 — Operational observability and durable inbox recovery

## Operational context

Gateway accepts exactly one correlation header matching the existing
bounded ASCII format. Missing, invalid and repeated values get a generated
UUID. The normalized value travels with forwarded requests, live Identity
checks and JWKS calls. Servlet applications scope correlation to the
request thread and propagate it on synchronous HTTP calls. Gateway uses
Reactor context for async propagation and binds MDC only around synchronous
log calls. Each MDC scope restores its previous value. Background pipeline
logs correlate by validated event UUID and bounded outcomes or failure
categories. IDs and payload data stay outside metric labels.

Reuse existing Micrometer HTTP, scheduler, projection, outbox, Kafka and
inbox instrumentation. Dedicated sampling threads query PostgreSQL at a
fixed delay using short statement timeouts. Scrapes read in-memory
snapshots. Oldest-row ages use database time and partial indexes. Counts
stop at 1,000 rows. An unavailable measurement is NaN and a successful
empty measurement is zero. Sampler failures leave pipeline work and
health probes independent.

| Scope | Added operational gauges |
| --- | --- |
| Monitoring | Oldest eligible probe delay, oldest pending transition and outbox ages, expired outbox claims, outbox retry backlog |
| Incident | Oldest pending inbox receipt age, retry and quarantine backlog, listener state, local consumer maximum lag |

Consumer state and local lag are read independently of the PostgreSQL
sampling cycle so blocked database acquisition cannot stale Kafka status.
Consumer lag uses existing native Kafka meters without a broker polling
loop. Existing Kafka connection and producer error meters and the relay
and ingestion counters inform broker, DLT and exhausted retry diagnosis.
Native Kafka measurements may be absent while clients are inactive.
Actuator exposure and probes remain unchanged. Optional listener
degradation does not fail core readiness.

## Quarantine and guarded recovery

Incident V6 supports QUARANTINED with a timestamp, failed attempt count
and sanitized failure category. Quarantine is disabled by default and
uses ten failed business attempts when enabled. The processor rolls
back business work before recording quarantine. A guarded write records
the transition and audit entry together. Original receipts remain immutable.
Quarantined openings block their matching resolutions while unrelated work
continues. Ingestion offsets and the DLT stay independent.

The database-owner function requires event identity, organization,
expected state, exact quarantine timestamp and an operator reason.
EXECUTE is revoked from PUBLIC and may be granted to a dedicated
operator role. The function pins its search path. Requeue locks and
checks the precise generation, records the database login and resets
active retry state. Completed records remain immutable and two
concurrent requeues cannot both succeed. Audit rows preserve prior
attempts and failure category.

Deploy all upgraded Incident processors before enabling quarantine so
older processors cannot miss the quarantined opening dependency. See
the [event pipeline recovery runbook](../operations/event-pipeline-recovery.md)
for diagnosis, source retention limits, replay and requeue.
