# ADR 0032 — Incident Kafka transactional inbox

Incident receives alert lifecycle records from the Monitoring relay on
`opspilot.alert.lifecycle.v1` with group
`opspilot-incident-alert-lifecycle-v1`. Provision the topic explicitly.
Set `INCIDENT_KAFKA_CONSUMER_ENABLED=true` to opt in. The existing
`KAFKA_BOOTSTRAP_SERVERS`, `ALERT_LIFECYCLE_TOPIC` and
`INCIDENT_KAFKA_GROUP_ID` settings apply. One record-level listener
consumes with at most 25 records per poll and a three-minute poll interval
ceiling. Offset commits are synchronous with a two-second timeout. Kafka's
consumer container owns graceful shutdown. Disabled consumption leaves REST
startup and readiness independent of Kafka.

## Validation and storage

The listener decodes at most 16 KiB of JSON per record. It validates the
eight-field envelope, typed opening and resolution payloads, canonical
UUIDs, timestamp consistency, supported enums and the tenant/service key.
Duplicate JSON properties, trailing documents and fields outside the v1
contract are rejected. Byte-array deserialization avoids Java type headers.
The Kafka producer principal and topic ACL form the production trust
boundary. The listener performs no cross-service HTTP authorization calls.

Flyway V4 creates `alert_event_inbox`. The original event UUID is the
primary key. A row stores tenant, service and alert IDs, full JSONB envelope,
occurrence and database receipt timestamps, and the first Kafka topic,
partition and offset. PostgreSQL prevents updates to receipt and event
data while permitting business status to change. Tenant-scoped pending
queries are bounded and ordered by receipt time and event ID. There are
no foreign keys to Monitoring records or preexisting incidents.

## Transactions, offsets and failures

Insert with ON CONFLICT DO NOTHING, then compare the validated JSONB
envelope if an event ID already exists. At READ COMMITTED the comparison
sees the committed winner of a concurrent insert. JSON object member order
and whitespace are irrelevant. A duplicate leaves its original receipt
unchanged. Conflicting immutable content fails closed.

A short PostgreSQL transaction commits before manual immediate
acknowledgement. PostgreSQL errors and commit failures propagate to the
listener without acknowledgement. If Kafka cannot commit the offset after
database commit, replay finds the durable inbox row and acknowledges it
without reinsertion. Treat delivery as at least once.

Validation errors, conflicting identities, database errors and observable
acknowledgement failures stop the local listener container. No record is
silently skipped, acknowledged by the error handler or retried in a tight
loop. The failed partition can block indefinitely and this instance stops
handling its other assignments too. Another group instance may encounter
the same failure. Investigate the sanitized category and broker offsets,
correct transient infrastructure failures, then restart the listener or
the service. A poison record requires explicit operational recovery or a
future durable dead-letter policy. Kafka retention limits available replay.
Metrics use low-cardinality outcome and category labels.

## Future business processing

Receipt leaves the row PENDING even after Kafka acknowledges its offset.
Source partition and offset describe broker order on that partition.
Database receipt timestamps provide no global order. Late records and
historical resolutions are valid even without an opening receipt.
OP-11.4 will consume pending inbox rows for business processing. Ingestion
alone creates no incident, association or timeline entry.
