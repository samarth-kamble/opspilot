# ADR 0031 — Monitoring outbox Kafka relay

Monitoring can relay committed alert lifecycle events to the Kafka topic from
ADR 0030. The relay is disabled by default. Outbox capture remains part of
the alert projection transaction and continues during broker outages.

## Local operation

```sh
docker compose up -d kafka
sh infrastructure/docker/kafka/provision-alert-lifecycle.sh
export KAFKA_BOOTSTRAP_SERVERS=localhost:9092
export MONITORING_KAFKA_PRODUCER_ENABLED=true
./mvnw -pl services/monitoring-service spring-boot:run
```

Supply the existing Monitoring database and service settings before startup.
Set the existing projection flags as needed to process new observations.
The relay uses the configured lifecycle topic and can also drain pending
events captured before enablement.

| Variable | Default |
| --- | --- |
| MONITORING_KAFKA_RELAY_POLL_MS | 1000 |
| MONITORING_KAFKA_RELAY_CONCURRENCY | 4 |
| MONITORING_KAFKA_RELAY_SHUTDOWN_MS | 30000 |
| MONITORING_OUTBOX_BATCH_SIZE | 25 |
| MONITORING_OUTBOX_LEASE_SECONDS | 30 |

## Backpressure and transaction boundaries

Each publisher slot runs one fixed-delay task and claims one event directly
when ready to send. The number of slots is capped by the existing outbox batch
limit. A process-lifetime UUID identifies the worker instance. PostgreSQL
SKIP LOCKED and fencing coordinate ownership across processes.

Claiming commits before Kafka communication. A database-clock check verifies
current fenced ownership and enough remaining lease for the producer enqueue
timeout, broker delivery timeout and a six-second completion margin. Startup
validates the lease and shutdown budgets. The send uses the original stored
envelope and tenant/service partition key. Completion runs in a separate
fenced database transaction after the Kafka future confirms acknowledgement.

## Recovery and shutdown

Send failures record a bounded category through fenced retry with capped
exponential backoff. Expired or superseded claims cannot change database state.
A database completion error after broker acknowledgement leaves the pending
lease recoverable. Fencing cannot stop an already-started network send.
Every republication keeps the original event ID. This is at-least-once
publication and acknowledgement can precede a crash or failed database update.

Pending openings block their matching resolutions. Other episodes can publish
concurrently. Partition affinity keeps a tenant/service pair on one partition
at a fixed partition count. Multiple workers and ambiguous sends can produce
late or duplicate records, so partition order can differ from occurrence order.

Shutdown stops recurring claims and waits up to the configured budget for
in-flight work. An interrupted or abandoned publication remains recoverable
by lease expiry. Metrics under monitoring.outbox.relay distinguish Kafka
acknowledgements, publication duration and failures, active publishers,
cycles and database errors. Outbox processing metrics retain responsibility
for successful completion, retries and stale updates.
