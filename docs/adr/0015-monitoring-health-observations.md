# ADR 0015 — Monitoring health observations

## Decision

A completed check carries its execution UUID, tenant, service, configuration
and revision together with the executor outcome. The outcome records the
execution start time and monotonic elapsed time. Capture the revision before
starting any check. The observation service applies completed checks in a
short transaction. HTTP execution takes place outside that transaction.

The pure state machine applies these rules:

- A successful target check clears failures and increments successes. UNKNOWN
  and DEGRADED become HEALTHY. DOWN requires the configured consecutive success
  threshold. HEALTHY remains HEALTHY.
- A failed target check clears successes and increments failures. The status is
  DEGRADED below the failure threshold and DOWN at or above it. DOWN remains DOWN.
- Counters saturate at the integer limit. Only target outcomes update last checked
  time, response time and the corresponding last success or failure timestamp.
- Internal failures and security rejections preserve the target status, counters
  and timestamps. PAUSED services accept no observations.

A target transition uses the execution start time for `status_changed_at`,
bounded below by the prior value in case an administrative change has a later
timestamp. An unchanged status preserves this timestamp. Database update timestamps
reflect when the observation was processed.

## Fencing and transaction boundaries

Management and observation processing both acquire the tenant-scoped service
row lock first, then read configuration and state within the same transaction.
V2 adds a configuration revision starting at 1. Changes to the endpoint, method,
expected statuses, interval, timeout or thresholds advance it, as do transitions
into pause, resume or deactivation. Idempotent repeats preserve the revision.
Updating monitoring semantics or resuming resets the existing current observation
fields and ordering timestamp. Changes preserve a paused configuration.

Processing checks tenant, service and configuration together. It discards
observations for inactive or paused services, mismatched identities, obsolete
revisions, duplicate executions and start times at or before the last accepted
observation. Both target and diagnostic observations advance that ordering
timestamp. Equal timestamps use first acceptance, at PostgreSQL microsecond
precision. Existing state uses its last target check as the initial ordering
timestamp where available.

A unique execution UUID also protects against concurrent submissions targeting
different service rows. The insert handles only the execution UUID conflict
without aborting the transaction. All other database errors roll back report
insertion and state updates together. The processing result includes acceptance,
rejection reason, previous and current status, transition indicator, execution
ID and timestamp. Rejected observations create no history records.

## History compatibility

V2 adds a dedicated outcome kind to history, extends its allowed diagnostic
categories and records execution UUID and configuration revision. The history
response retains `success` and adds `outcomeKind`, `executionId` and
`configurationRevision`. Use the outcome kind to distinguish target failures
from diagnostic observations. Stored error messages are fixed messages derived
from the category. Raw exception content is excluded.

V1 history is preserved. Legacy rows have no execution UUID or revision.
A legacy `SECURITY_BLOCKED` row is reported as SECURITY_REJECTED. The remaining
legacy rows map to SUCCESS or TARGET_FAILURE from the stored success flag.
V1 rows lack enough metadata to distinguish other diagnostic outcomes.

## Follow-up scope

A future distributed scheduler needs bounded due-work selection, leases,
execution deadlines, clock coordination across workers and a stable execution
UUID across persistence retries. OP-07 needs transactional durable alert
integration so an accepted transition and its alert record can commit together.
This milestone adds no scheduler, automatic HTTP execution or alert publication.
