# ADR 0016 — Distributed health check scheduler

## PostgreSQL claims and leases

Each scheduler instance generates a worker UUID. PostgreSQL selects a bounded
batch of due enabled configurations attached to active services, ordered by
effective eligibility time and configuration ID. A claim locks service rows
with `FOR UPDATE OF s SKIP LOCKED` and rechecks each candidate in a fresh
READ COMMITTED statement before writing its lease. Claiming, management
changes and observation completion all lock the service row before accessing
the dependent configuration and state. HTTP execution starts after the claim
transaction commits and runs outside a database transaction.

A claim generates an execution UUID, increases the configuration's fencing
token, and returns the saved revision and an immutable request snapshot. V3
stores the worker UUID, expiration, execution UUID and fence on the health check
configuration. The ownership columns are set or cleared together. The token
survives lease release, configuration changes, and retention. At the BIGINT
limit the configuration becomes unclaimable rather than wrapping.

The database clock decides when an execution is due or ownership has expired.
Leases last 45 seconds with no renewal. The secure executor bounds the HTTP
check to 30 seconds, the worker has a 31-second outer wait, and completion uses
a five-second transaction budget. The remaining time allows for dispatch.
Scheduled observations use the database claim timestamp, taken just before
dispatch, as their canonical check time. Elapsed HTTP time remains the
executor's monotonic measurement.

Completion revalidates worker UUID, execution UUID, fencing token,
configuration revision, tenant, service and unexpired ownership under the
service lock. It reuses the observation processor and checks ownership again
when clearing the lease. History, applicable current health changes, lease
release and next due time commit together. If the lease expires before release,
or persistence fails, the transaction rolls back. A superseded worker cannot
write history, update state or release a replacement lease. The pre-scheduler
observation entry point is limited to scheduler-disabled instances and
configurations that have never been leased.

A meaningful configuration change, pause, resume or deactivation advances the
revision and invalidates any incompatible lease. Idempotent changes preserve
ownership. Expired leases are reclaimable with new execution UUIDs and
higher fencing tokens. Outbound attempts are at least once when due work is
retried after failures, and may overlap a stale attempt during recovery.
Fenced persistence is idempotent for a claim.

## Polling and completion

Scheduling is disabled by default. When enabled, a Spring fixed-delay poll
claims only as many jobs as there are free local worker slots. A fixed-size
platform thread pool runs the secure executor and performs completion off the
Reactor event loop. Outstanding claimed work is bounded by local concurrency.
Shutdown stops new polling, gives workers up to five seconds to finish, then
interrupts remaining work and cancels pending HTTP subscriptions. Unfinished
claims recover through expiration.

The next due time is the database completion time plus the configured check
interval. Success, target failure, internal error and security rejection use
the same delay. A target failure is one observation and has no immediate
retry. Internal and security outcomes remain diagnostic. A valid completion
discarded by the observation ordering or duplicate checks also moves the due
time forward. A failed persistence transaction or cancellation leaves the
lease to expire. New or resumed enabled health checks are due immediately.
After downtime each due configuration makes one attempt before returning to
its normal delay.

## Retention and metrics

Cleanup deletes one indexed batch per run using oldest-first ordering and
`FOR UPDATE SKIP LOCKED`. Concurrent cleaners can delete different batches.
The default retention window is 30 days. The unique history execution UUID
prevents duplicates while the row is retained. After pruning, the persistent
configuration fence and current lease still reject replay of old claims.
Cleanup only deletes history rows.

Micrometer instruments use the `monitoring.scheduler` prefix and record
claims, expired-lease reclaims, rejected completions, active workers, scheduling
delay and completed checks by outcome. Tenant IDs, service IDs and endpoints
are excluded from metric tags and scheduler messages. Export uses the
deployment's configured Micrometer registry. Actuator HTTP exposure stays
limited to health.

## Configuration and local startup

| Variable | Default | Valid range |
| --- | --- | --- |
| `MONITORING_SCHEDULER_ENABLED` | `false` | Boolean |
| `MONITORING_SCHEDULER_POLL_INTERVAL_MS` | `1000` | 100–60000 ms |
| `MONITORING_SCHEDULER_CONCURRENCY` | `4` | 1–16 workers per instance |
| `MONITORING_HISTORY_RETENTION_DAYS` | `30` | 1–365 days |
| `MONITORING_HISTORY_RETENTION_BATCH_SIZE` | `500` | 1–1000 rows |
| `MONITORING_HISTORY_CLEANUP_INTERVAL_MS` | `60000` | 1000–86400000 ms |

With a dedicated local Monitoring database and the existing Monitoring and
Identity environment values exported, start the scheduler explicitly:

```sh
docker compose up -d postgres
# Provision once if the local database does not exist.
sh infrastructure/docker/postgres/provision-monitoring.sh
MONITORING_SCHEDULER_ENABLED=true SPRING_PROFILES_ACTIVE=local-dev \
  ./mvnw -B -ntp -pl services/monitoring-service spring-boot:run
```

Controlled loopback fixtures still require the exact hostname and port in
`MONITORING_CHECK_DEVELOPMENT_ALLOWLIST` and a loopback-only DNS mapping.
For deployed instances, existing endpoint policy and egress controls apply.

## Remaining limits

The global due queue has no tenant fairness or cluster-wide quota.
Throughput scales with instance count and database capacity. Retention can
lag its cutoff under sustained write load. There is no partitioning or external
archive. Deployment still needs its own egress policy, database capacity
planning, timezone-independent clock synchronization and metrics export.
