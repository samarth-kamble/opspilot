# Event pipeline recovery

Use authorized PostgreSQL and Kafka credentials for the owning service
database and source cluster. Record the incident or change reference and
the tenant and event IDs. The health probes report core process availability.
A healthy probe can coexist with delayed processing or a stopped listener.

## Locate the blocked stage

- A growing health-check delay points to scheduler capacity or active leases.
  Verify enablement and inspect probe counters before changing limits.
- A growing alert transition age points to projection. Inspect the oldest
  pending transition and failure category. A failing service head delays
  later transitions for that service.
- A growing outbox age with retries or expired claims points to publication.
  Verify the broker, producer credentials and topic ACL. Expired leases
  are eligible for automatic fenced reclaim. A pending opening continues
  to block its matching resolution. Preserve both event IDs.
- Consumer state 0 means disabled, 1 means enabled but stopped, and 2
  means running. Running does not certify broker connectivity or assignment.
  Inspect the consumer group if local lag is unavailable or growing.
- A growing inbox age despite successful ingestion points to business
  processing. Check its separate enablement flag, retries, quarantine
  count and matching opening dependencies.

Snapshots refresh every 30 seconds by default. NaN means measurement
unavailable. Zero means a successful empty measurement. Count samples
cap at 1,000, which means at least that many. Read bounded metadata
without selecting payload columns.

```sql
-- Monitoring database
SELECT id, event_type, created_at, attempts, retry_at, failure_category
FROM health_transition_events WHERE processed_at IS NULL
ORDER BY created_at LIMIT 25;

SELECT event_id, event_type, created_at, next_attempt_at, attempts,
       lease_expires_at, failure_category
FROM alert_outbox WHERE publication_status = 'PENDING'
ORDER BY created_at LIMIT 25;

-- Incident database
SELECT event_id, organization_id, alert_id, received_at, processing_status,
       next_attempt_at, quarantined_at, attempts, failure_category
FROM alert_event_inbox WHERE processing_status IN ('PENDING', 'QUARANTINED')
ORDER BY received_at LIMIT 25;
```

## Broker, consumer and dead-letter recovery

In local Compose use the internal broker listener. In a deployment use
its authenticated bootstrap address and approved client configuration.

```sh
docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server kafka:29092 --describe --topic opspilot.alert.lifecycle.v1.dlt
docker compose exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server kafka:29092 --describe --group opspilot-incident-alert-lifecycle-v1
```

Compare committed offsets, log end offsets and lag by partition. For
exhausted ingestion retries or DLT publication failure, check broker
reachability, topic existence, ACLs, PostgreSQL and the sanitized
listener stop category. Correct the cause before restarting the listener
through the service lifecycle. It resumes from the committed offset.
Outbox retries resume automatically after broker recovery.

Use an independent read-only consumer with explicit partition and offset
for DLT investigation. Restrict source and DLT reads. Diagnostics contain
stable source coordinates and a payload digest. Source bytes can expire
before the diagnostic, and source contents may be sensitive and untrusted.
Deduplicate diagnostics by cluster, topic lifetime and dead-letter
identity. After an approved correction, replay the same valid logical
event with its original ID and tenant/service key. Investigate conflicting
IDs before authorizing a new event. Verify the inbox outcome and timeline.
See ADR 0034 for validation and acknowledgement details.

## Requeue a quarantined business event

The Incident database owner may grant EXECUTE on the recovery function
and column-limited read access to an approved operator role. The
function has no PUBLIC execution privilege. Grant schema usage where
required. Operators need no inbox UPDATE privilege. Use named database
logins because the audit records session_user. Database owners remain
trusted administrators.

```sql
-- Run as the Incident database owner for an approved existing role.
GRANT EXECUTE ON FUNCTION public.requeue_quarantined_alert_event(uuid,uuid,text,timestamptz,text)
    TO incident_recovery_operator;

-- Use inspected identifiers and the exact quarantine timestamp.
SELECT public.requeue_quarantined_alert_event(
    :'event_id'::uuid, :'organization_id'::uuid, 'QUARANTINED',
    :'quarantined_at'::timestamptz, :'operator_reason');
```

Fix the cause first. Use a bounded reason with an investigation reference
and no secrets. The function verifies tenant, state and quarantine
generation and locks the row. Success restores due PENDING status,
resets active attempts and appends audit evidence. A false result means
the supplied row and generation are ineligible. Inspect before trying
again. An opening continues blocking its matching resolution until the
opening processes successfully.

Avoid blindly advancing offsets, deleting pending rows, editing
immutable content or manually completing outbox rows. Business
quarantine is stored in Incident PostgreSQL and stays outside the DLT.

## Meter names

| Signal | Meter |
| --- | --- |
| Due probe delay | monitoring.scheduler.due.delay.seconds |
| Oldest pending alert transition | monitoring.alert.pending.age.seconds |
| Oldest pending outbox event | monitoring.outbox.pending.age.seconds |
| Expired outbox claims | monitoring.outbox.claims.expired |
| Outbox retry backlog | monitoring.outbox.retry.backlog |
| Oldest pending inbox event | incident.inbox.pending.age.seconds |
| Inbox retry backlog | incident.inbox.processing.retry.backlog |
| Quarantine backlog | incident.inbox.quarantine.backlog |
| Local listener state and lag | incident.inbox.consumer.state, incident.inbox.consumer.lag.max |
| Existing Kafka client evidence | kafka.consumer.connection.count, kafka.producer.connection.count, kafka.producer.record.error.total |
