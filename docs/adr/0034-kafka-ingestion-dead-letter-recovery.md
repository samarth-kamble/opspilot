# ADR 0034 — Kafka ingestion retries and dead-letter recovery

## Failure classification and offsets

Malformed contracts, unsupported versions and event types, key mismatches
and conflicting reuse of an event ID are permanent ingestion failures.
Decode the record before attempting persistence. Retry known transient
database failures with Spring's capped exponential backoff and a fresh
inbox transaction. The defaults allow three total attempts with a
one-second initial delay and a five-second cap. One record per poll
bounds the work between polls and preserves partition order.

Valid events commit to PostgreSQL before the listener acknowledges the
Kafka record. Identical replays retain the first receipt. Exhausted
transient failures and unclassified persistence failures stop the
container with the failed source offset available for replay. The
container also stops on observable offset commit failures. Broker
connectivity is handled by the Kafka client. Business-processing errors
occur after durable ingestion and remain subject to PostgreSQL inbox retry.

## Dead-letter records

Provision the source topic and `opspilot.alert.lifecycle.v1.dlt` with
`sh infrastructure/docker/kafka/provision-alert-lifecycle.sh`. Both topics
default to three partitions, one replica, minimum ISR one and delete
cleanup. The DLT defaults to 14 days. Run provisioning again to check
existing settings. The script reports drift and requires an explicit
operator decision for any changes. Apply production replication and
minimum ISR through the deployment's approved topic administration.

The diagnostic is version 1 JSON without Java type headers. Its key
and deadLetterId are the original topic, partition and offset joined
with colons. Identity is stable within the source cluster and topic
lifetime. The record also contains the failure timestamp, ingestion
attempt count, category, SHA-256 digest of the original bytes and an
event UUID only after contract validation. No original payload, Kafka
headers or arbitrary exception text is copied. For a null value the
digest is computed over zero bytes.

The listener waits for the DLT producer's acknowledgement with
`acks=all`, idempotence and bounded timeouts before acknowledging the
source offset. The same listener acknowledges both paths. The stopping
error handler never acknowledges a failed record. If acknowledgement
fails after a successful DLT publication, replay may publish the same
diagnostic identity again. DLT delivery is at least once.

## Operator recovery

Use TLS, authenticated clients and least-privilege topic ACLs in
production. Grant the Incident ingestion principal source-read,
group-consume and DLT-write access. Restrict DLT reads and source
record inspection to authorized operators in the source cluster.

1. Read the diagnostic and deduplicate by cluster, topic lifetime and
   deadLetterId. Check source coordinates and category.
2. Use an independent read-only consumer with explicit partition and
   offset to inspect the source bytes if they still exist. Malformed
   source data is available only within source retention. Handle this
   data as untrusted and potentially sensitive.
3. Correct producer or infrastructure defects. Restart a stopped listener
   to replay from its existing group offset. For a record already
   dead-lettered, publish a corrected contract only after validating
   its identity and tenant/service key. Preserve the original event ID
   for an unpersisted logical event. A conflicting reused ID needs
   investigation before any new event is authorized. Never overwrite
   the existing inbox event.
4. Verify broker offsets, inbox state and the existing incident timeline.
   Keep a separate investigation record when the source bytes expired.

Configuration stays opt-in through INCIDENT_KAFKA_CONSUMER_ENABLED.
ALERT_LIFECYCLE_DLT_TOPIC and ALERT_LIFECYCLE_DLT_RETENTION_MS configure
topic provisioning. Incident retry settings use INCIDENT_KAFKA_MAX_ATTEMPTS,
INCIDENT_KAFKA_RETRY_INITIAL_MS and INCIDENT_KAFKA_RETRY_MAX_MS.
Metrics distinguish scheduled retries, exhaustion, permanent failure
categories, confirmed DLT publications and stops. Existing inbox
business dispositions and retry metrics remain separate.

## Verification

The Incident suite used disposable PostgreSQL and Kafka 4.1.1. It checked
broker offsets when DLT publication failed, when recovery succeeded and
after transient database retries exhausted. An injected acknowledgement
failure after real DLT publication reproduced the same diagnostic ID on
replay. The frontend regression renders the neutral resolution heading
and the backend's administrative reason without adding a recovery claim.

The packaged Java simulator, Identity, Gateway, Monitoring and Incident
services passed the complete workflow against disposable PostgreSQL, Redis
and Kafka. The run enabled scheduled health probes, alert projection,
outbox relay, Kafka ingestion and inbox processing. It used bounded polling
against Gateway and checked the corresponding database rows.

| Steps | Verified result |
| --- | --- |
| A–B | Gateway authenticated a fresh workspace and registered the simulator health endpoint. |
| C–D | A simulator 503 led to a scheduled DOWN transition. |
| E–H | One alert opened, its outbox event reached PUBLISHED, and the inbox marked it PROCESSED with CREATED for the correct tenant and service. |
| I–J | Gateway returned one alert link and system evidence. Two more persisted failures produced no duplicate alert, opening event or incident. |
| K–L | Simulator recovery resolved the alert. The resolution was published and processed, and Gateway returned SERVICE_RECOVERED evidence while the incident stayed OPEN. |
| M–N | Gateway resolved the incident manually. A subsequent simulator 500 outage created a distinct alert episode and automatic incident. |
