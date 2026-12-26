# ADR 0030 — Kafka foundation and alert lifecycle contract

## Local provisioning and production configuration

Compose uses the existing ARM64-compatible Apache Kafka 4.1.1 image and a
single combined KRaft broker/controller with persistent storage at
`/var/lib/kafka/data`. Host clients use `localhost:9092`, Compose clients use
`kafka:29092`, and the controller quorum uses `kafka:9093`. Plaintext listeners
are for local development only. Production requires a separately managed
cluster, TLS, authenticated service principals and topic/group ACLs.
Use replication factor 3 and minimum in-sync replicas 2 as a production
baseline. Boot 4.2.0 manages Spring Kafka 4.2.0 and Kafka clients 4.4.0.

Run `sh infrastructure/docker/kafka/provision-alert-lifecycle.sh` from the
repository root after the broker is healthy. Export overrides before running
the script. Defaults are topic `opspilot.alert.lifecycle.v1`, three partitions,
one replica and minimum ISR one, with seven days of delete retention.
The script creates an absent topic and checks an existing topic for drift.
Broker and application automatic topic creation are disabled.

## Wire contract

Keys are UTF-8 canonical lowercase `organizationId:serviceId` UUID pairs.
Values are UTF-8 JSON objects with `eventId`, `eventType`, `schemaVersion`,
`organizationId`, `aggregateType`, `aggregateId`, `occurredAt` and `payload`.
Schema version is integer 1 and aggregate type is `ALERT`. The aggregate UUID
is the episode ID and equals `payload.alertId`. UUIDs are strings and timestamps
are UTC ISO-8601 strings. Preserve original IDs and timestamps on replay.
Java type headers are disabled.

- [ALERT_OPENED example](../contracts/alert-lifecycle/v1/opened.json) contains
  alert and service IDs, severity, source, title, firstSeenAt and openingType.
  occurredAt equals firstSeenAt. openingType is SERVICE_DOWN, RECONCILED_DOWN
  or EXTERNAL_FIRING.
- [ALERT_RESOLVED example](../contracts/alert-lifecycle/v1/resolved.json)
  contains alert and service IDs, severity, source, firstSeenAt, lastSeenAt,
  resolvedAt and resolutionReason. occurredAt equals resolvedAt. Reasons are
  SERVICE_RECOVERED, MONITORING_PAUSED, MONITORING_RECONFIGURED,
  SERVICE_DEACTIVATED, STATE_RECONCILED, EXTERNAL_RESOLVED and INTEGRATION_DISABLED.

Severity is CRITICAL, HIGH, MEDIUM, LOW or INFO. Source is HEALTH_CHECK or
EXTERNAL_WEBHOOK. Preserve the distinction between recovery, retirement,
reconciliation and producer-reported resolution. Exclude credentials, JWTs,
raw webhook bodies and arbitrary HTTP content. A future adapter must check
version and type before interpreting payloads. Unsupported records must
avoid domain processing and await an explicit failure and offset policy.

## Delivery and ordering

Monitoring prepares a String key and JSON producer with acks=all, idempotence,
five in-flight requests, ten retries, a 5-second request timeout and a
15-second delivery timeout. The future relay publishes after a claim commits
and completes after a broker acknowledgement. Producer idempotence covers
broker retries within a producer session. Outbox republication after a
database completion failure still permits duplicate delivery.

Incident prepares String keys and raw bytes for explicit JSON dispatch,
earliest reset for a new group, manual acknowledgement, a 25-record poll
limit and a 60-second maximum poll interval. The future listener acknowledges
after database processing commits. The group defaults to
`opspilot-incident-alert-lifecycle-v1`. Replay is bounded by topic retention.

A tenant/service key keeps records on one partition at a fixed partition count.
Kafka orders records within a partition and permits parallel processing across
partitions. There is no global ordering. Busy services can concentrate load on
one partition. Increasing partition count can remap keys while their history
remains on older partitions. Incident must retain its database concurrency
and tenant integrity protections.

Both services use `KAFKA_BOOTSTRAP_SERVERS` and `ALERT_LIFECYCLE_TOPIC`.
`MONITORING_KAFKA_PRODUCER_ENABLED` and `INCIDENT_KAFKA_CONSUMER_ENABLED`
default to false and are reserved for later delivery adapters. REST startup,
readiness, projections and outbox capture are independent of broker health.
