# ADR 0033 — Incident inbox business processing

Kafka receipt and business processing remain separate. The existing Kafka
listener commits receipt before acknowledging its offset. The Incident inbox
processor can drain pending rows independently of the listener and requires
no network access.

## Processing and locking

Each process runs one fixed-delay poller. Each poll handles up to 25 rows
by default, one short PostgreSQL transaction per event. The selection uses
FOR UPDATE SKIP LOCKED and database time. Pending openings block resolution
for their own tenant and episode, including during retry delay. Unrelated
episodes remain eligible. Receipt time and offset do not provide global order.

The transaction holds the inbox row and may lock one tenant-scoped incident
row. Opening processing uses the existing correlation decision inside the
processor transaction. The legacy standalone correlation entry point keeps
its bounded transaction retries. The active automatic incident and alert link
unique constraints arbitrate races with other processors and manual writers.
The inbox path retries the entire business transaction after rollback and
re-evaluates ownership and incident status on every attempt.

## Business effects

An opening associates its episode with the active automatic incident for
its organization and service or creates an OPEN incident with source
ALERT_CORRELATION. Existing associations, including manual and resolved
incidents, are preserved. INFO maps to LOW. New links can escalate severity
and append system evidence. They cannot automatically downgrade severity.

A resolution with an associated incident appends ALERT_RESOLUTION_RECORDED
with the original resolution reason and occurrence time, even if the
incident is already closed. The message distinguishes verified recovery,
external producer resolution, administrative retirement and reconciliation.
It does not change incident status or severity. An unmatched resolution
is marked RESOLUTION_UNMATCHED. An opening that arrives after that
disposition uses normal correlation. It does not synthesize recovery
evidence from the previously unmatched record. Repeated resolutions do not
add a second evidence entry after one has been recorded for the episode.

## Atomicity, retries and operations

V5 adds disposition, processed time, attempts, next attempt and bounded
failure category. A database transaction commits changes to the incident,
alert association, timeline and inbox completion together. Completed rows
and original receipts are immutable. After rollback, a separate transaction
can schedule capped exponential retry if the row is still pending with
the same attempt count. That update skips rows being handled by another
processor. A crash before retry bookkeeping leaves the event eligible
with no partially committed effects.

Enable with INCIDENT_INBOX_PROCESSOR_ENABLED=true. Polling defaults to
1000 ms, batch size to 25, initial retry delay to 1000 ms and retry cap to
60000 ms. Batch size is bounded to 100. Existing Kafka startup flags
remain independent. Metrics under incident.inbox.processing count
committed dispositions, escalations, failures and scheduled retries.
Persistent failures remain pending and may delay their matching resolution.
Dead-letter handling and retention remain future work.
