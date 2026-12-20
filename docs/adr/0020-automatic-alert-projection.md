# 0020. Project Monitoring lifecycle records into alert episodes

## Condition identity and episode evidence

The availability condition uses SHA-256 over the UTF-8 bytes of
`v1|<organization UUID>|<service UUID>|HEALTH_CHECK|SERVICE_UNAVAILABLE`.
UUID strings use Java's canonical lowercase representation. None of the fields permits the separator. The output is 64 lowercase hexadecimal characters. Each digest is local to one invocation. Configuration revision determines episode applicability and is excluded from condition identity.

An accepted threshold crossing opens one HIGH, FIRING episode. HIGH is an initial operational policy. Customer impact is unknown. A verified recovery resolves only a matching service/configuration/revision episode. A later crossing opens a new UUID with the same fingerprint. An unmatched recovery is a processed no-op. Distinct abnormal evidence increments occurrence_count and advances last_seen_at; recovery and administrative evidence leave both alone. Repeated DOWN probes remain in health history. Uniqueness on source evidence and on the tenant's firing fingerprint remains authoritative.

## V5 and administrative history

V5 extends the V4 stream in place. HTTP records require their real execution identity, configuration and status transition. Administrative and discovery records carry no execution identity or observation statuses. A meaningfully changed configuration, pause, resume or deactivation records its kind in the same transaction that changes the service/configuration under the service lock. Configured administrative records identify both revisions. A pause or deactivation before configuration is valid. No-op management calls, initial configuration and descriptive edits produce no retirement event.

Episodes created by the processor reference the opening source, config and revision through a tenant/service-consistent foreign key. V4 episodes keep their original unknown provenance. Pause, replacement and deactivation retire the previous lifecycle with their distinct reasons. Resume alone opens nothing. A demonstrably obsolete episode with an unprovable retirement cause gets STATE_RECONCILED, including when discovered while applying a newer outage. The actual detection time and evidence are retained. Recovery requires an authoritative target recovery event.

## Distributed processing and commit boundary

Each opt-in instance synchronously runs bounded, database-only transactions. A claim selects an eligible stream head, locks the **service** with FOR UPDATE SKIP LOCKED, then rereads its oldest pending record and retry eligibility. Competing instances can progress other services. Per-service sequence order covers both observations and administrative changes. A lower global sequence can commit after a higher one on a different service. Discovery always inspects pending work; there is no global high-water mark.

For one input, the episode insert/update, bounded occurrence, provenance and processed marker commit in one transaction. For example, if recovery updates the firing episode and the marker write fails, PostgreSQL rolls back both resolution and evidence. The next attempt sees the same firing episode and pending recovery. Replaying evidence already associated with an episode cannot increment its counter. Database uniqueness conflicts roll back. JDBC episode mutations advance the optimistic version. No external call occurs in the transaction.

Health and alert state are eventually consistent. An outage and a later recovery queued before processing still produce a historical resolved episode. Discovery never suppresses such an outage just because the latest health is healthy. Sequence determines order. Evidence preserves observed_at, including the start of a scheduled probe. Episode resolution normally uses observed_at. A recovery probe can start before bootstrap detection and complete after it; in that case the reconciled episode closes at the recovery record's creation time, with the earlier probe timestamp retained as evidence. Other contradictory lifecycle times fail the database constraint and remain pending for investigation.

## Retry, capacity and measurement

The processor starts a separate short transaction for failure bookkeeping only after the effects transaction rolled back. It reacquires the service lock and checks head ID, pending status, observed attempt count and eligibility before writing a sanitized failure category and a database-clock retry deadline. Exponential delay caps at the configured maximum; the integer counter saturates. A poison head blocks only that service's ordered stream. There is no discard threshold. Database outages also trigger per-instance bounded backoff. PostgreSQL releases transaction locks on session loss. These guarantees concern committed effects; execution attempts can repeat.

Each cycle is limited by configured batch size and a two-second budget for starting transactions. Individual transactions have a five-second timeout. A local overlap guard spans processing and reconciliation. No additional worker pool is allocated. Micrometer counts committed outcome by bounded event type, retries, transaction failures and poll failures, and records cycle duration. Operational logging includes processor settings and capped retry diagnostics. No tenant IDs or endpoint labels are used.

## Reconciliation

The optional reconciler starts from DOWN states and firing episodes, skips services with pending events, locks a candidate service and rechecks the mismatch. Discovery and its evidence, opening or retirement and processed marker are atomic. An active, configured, enabled DOWN service without a firing episode gets RECONCILED_DOWN at detection time. It has no invented HTTP execution or original onset time. A paused, inactive, unconfigured, superseded or otherwise provably obsolete firing episode can be retired at discovery. A matching episode is not retired merely because health reads UNKNOWN. Legacy episodes missing provenance require explicit reconciliation; they cannot establish the current configuration lifecycle. Healthy services without alerts produce no records.

Candidate indexes support discovery, but scan cost depends on the population of DOWN services, active episodes and processing lag. There is no per-tenant fairness guarantee, operator replay UI, evidence-retention policy or production throughput measurement.

## Local operation and boundaries

With the existing dedicated database credentials exported, Identity configured and the simulator hostname mapped as documented in tools/service-simulator/README.md, run from the repository root:

```sh
SPRING_PROFILES_ACTIVE=local-dev \
MONITORING_CHECK_DEVELOPMENT_ALLOWLIST=simulator.example.test:8090 \
MONITORING_SCHEDULER_ENABLED=true \
MONITORING_ALERT_PROCESSOR_ENABLED=true \
MONITORING_ALERT_RECONCILIATION_ENABLED=true \
./mvnw -B -ntp -pl services/monitoring-service spring-boot:run
```

Both alert switches default to false. Reconciliation runs only when the processor is enabled. The independent health scheduler also defaults to false. Poll every 1000 ms with at most 25 events; retry starts at 1000 ms and caps at 60000 ms. Reconcile every 60000 ms with at most 100 candidates. See .env.example for all eight alert settings.

Monitoring owns these internal database effects. Public alert APIs, notifications, Incident Service workflows and Kafka delivery are separate milestones. Future publication requires a durable transactional boundary.
