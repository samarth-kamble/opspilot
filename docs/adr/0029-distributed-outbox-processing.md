# 0029. Distributed outbox processing (OP-10.2)

## Decision and boundaries

Monitoring coordinates access to the PostgreSQL outbox from ADR 0028. V9
extends V8 in place. Event capture still participates in alert projection.
Only the separate processing operations use independent, five-second
TransactionTemplate transactions. Nothing claims automatically. There is no
scheduler, endpoint, message broker or production publisher in this change.

A future OP-11 relay should supply its own nonzero worker UUID and available
capacity. Call claim outside any surrounding transaction. Wait for commit,
send the returned immutable envelope without holding database locks, then
call complete only after broker confirmation. Call fail for an unsuccessful
attempt using a fixed failure category. Both operations require the event ID,
worker ID and fencing token from the claim. A false result means ownership is
no longer valid. Discard that handle without touching the replacement lease.

## Claim and lifecycle ordering

PENDING includes waiting, leased and expired rows. V9 adds nullable paired
lease_owner UUID and lease_expires_at TIMESTAMPTZ, plus nonnegative BIGINT
fencing_token defaulting to zero. A lease requires a pending event, finite
expiration, positive attempt count and positive fence. V8 publication time,
immutability, uniqueness and tenant/service constraints remain in effect.

The claim statement compares the later of next_attempt_at and lease expiry
to PostgreSQL statement time. A partial expression index on pending rows
matches this eligibility time, creation timestamp and unique event ID.
The V8 pending index still supports inspection. The inspection method can
include leased or lifecycle-blocked rows and grants no ownership.

An indexed absence check prevents a resolution from being claimed while
an opening for the same organization and episode remains PENDING. This
includes locked, expired, leased and delayed openings. A resolution for a
pre-V8 episode with no captured opening is eligible. The dependency uses
event type and episode identity regardless of fingerprint or timestamp.
A failing opening can block its own resolution indefinitely. Other episodes
and tenants can proceed.

A bounded materialized candidate query uses FOR UPDATE SKIP LOCKED. Competing
workers skip locked candidates instead of waiting in line. An UPDATE RETURNING
in the same statement assigns ownership, sets expiry from the database clock,
increments the fence and counts the attempt. Expired leases need no cleanup
worker. The stored integer attempt count saturates at its maximum so retries
can continue. A BIGINT fence must never wrap. Exhaustion excludes that row
and would require operator intervention. Candidate sorting is deterministic
for a snapshot and provides neither fairness nor global commit ordering.

## Fenced updates and retries

Lock the matching pending row, then recheck event ID, owner, fence, status
and expiry against clock_timestamp() in the update after any lock wait.
Completion records the database publication timestamp and clears the lease
and failure category. Failure clears the lease, keeps PENDING and computes
next_attempt_at using database time and the stored attempt count. Only
TIMEOUT, UNAVAILABLE, REJECTED, SERIALIZATION and UNKNOWN are accepted.
Never supply exception text, payloads, tokens or broker responses.

| Setting | Default | Bounds |
| --- | ---: | --- |
| MONITORING_OUTBOX_BATCH_SIZE | 25 | 1–100, also limited by available capacity |
| MONITORING_OUTBOX_LEASE_SECONDS | 30 | 1–3600 |
| MONITORING_OUTBOX_RETRY_INITIAL_MS | 1000 | 1 through configured maximum |
| MONITORING_OUTBOX_RETRY_MAX_MS | 60000 | Initial delay through 86400000 |

Retry delay doubles from the initial value for each additional attempt.
Limiting the shift to 27 before applying the cap prevents overflow even for
a saturated counter. There is no attempt-based discard. Transactions roll
back on SQL or decoding failure. Counters under monitoring.outbox track
claimed rows, reclaimed leases, completions, retries and stale rejections
after transaction return without identifier labels.

## Delivery limitations

Choose the lease to cover dispatch and broker latency for the full batch.
A stopped worker leaves recoverable leases. Fencing protects database writes
but cannot cancel a send already in flight. A successful send followed by
failed completion may lead to duplicate delivery with the same eventId.
Plan for at-least-once delivery. OP-11 must address Kafka partition keys,
producer ordering, late duplicates, consumer idempotency and operational
handling of persistent failures. Database eligibility alone cannot establish
broker ordering. Publication, consumer processing and automatic retention
remain deferred.
