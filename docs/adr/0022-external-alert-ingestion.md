# 0022. External alert ingestion

## Contract and ownership

Monitoring owns generic inbound webhooks. Use the private Monitoring origin (locally
http://localhost:8082). Production ingress requires HTTPS and deployment-level
network restrictions. Gateway routing is deferred to OP-07.5.

Under /api/v1/alert-integrations, OWNER or ADMIN can POST a name, serviceId and
type GENERIC_WEBHOOK, POST /{id}/rotate-token, or DELETE /{id} to disable.
Every workspace role can GET the paginated collection and GET /{id}. The verified
workspace and registered service determine ownership. Creation and rotation return
a one-time token with Cache-Control: no-store. Transfer it to the producer's secret
store. Monitoring keeps only a SHA-256 digest of 32 random bytes encoded as a
URL-safe bearer credential. Rotation preserves the integration and its history.

Only POST /{id}/events accepts this credential. Send application/json with eventId
(up to 128 characters), conditionKey (200), positive integer sequence, FIRING or
RESOLVED status, alert severity, title (200), optional description (2000) and an
ISO timestamp occurredAt. Text is untrusted. Ownership and processing metadata
are server-controlled. Source time must be at or after the Unix epoch and within
five minutes of the future. The body limit is 16 KiB, including chunked requests.

## Acceptance and replay

The authenticated rate reservation and delivery acceptance both check current
credentials and service eligibility under the service lock. The ingestion transaction
records the delivery, advances the condition sequence and appends eligible work to
the existing service-local durable stream. A 202 receipt identifies the delivery
and its ACCEPTED, DUPLICATE or STALE disposition. Projection can still be pending.

Keep event IDs unique within the integration and sequences increasing per condition
across producer restarts. Gaps are valid. Retry with the original event ID and
payload. Identity comparison uses a versioned SHA-256 digest over validated fields
in fixed order, trimming surrounding text whitespace and normalizing timestamps
to microseconds. Each UTF-8 field has a four-byte big-endian length prefix, with
minus one for null. Changed content under the same ID or a reused sequence under
a different ID gets 409. An unseen lower sequence receives a durable stale receipt
and cannot open or resolve an alert.

## Projection and retirement

Enable MONITORING_ALERT_PROCESSOR_ENABLED=true to apply committed events. The
processor uses the same service lock, ordered pending head, retry handling and
atomic alert/evidence/processed-marker transaction as ADR 0020. The external
fingerprint uses the length-prefixed fields external-v1, organization UUID, service
UUID, integration UUID, EXTERNAL_WEBHOOK, EXTERNAL_CONDITION and condition key.
Firing evidence advances the episode count and updates severity and details.
Resolution preserves acknowledgement and closes the matching episode. Unmatched
resolutions are no-ops. Later firing opens a new episode. Evidence retains producer
time while episode lifecycle uses ingestion time.

Disabling an integration records an ordered retirement event. Service deactivation
retires its external episodes as well. Retirement handles at most 25 firing episodes
per transaction and retains the coordinator until completion. Each episode receives
distinct administrative evidence. HTTP monitoring configuration changes and
health-state reconciliation apply only to health alerts.

## Limits and local verification

MONITORING_WEBHOOK_RATE_PER_MINUTE defaults to 100 authenticated requests per
integration per database-clock minute. MONITORING_WEBHOOK_MAX_CONDITIONS and
MONITORING_WEBHOOK_MAX_PENDING both default to 1000 per integration. Duplicate
retries consume request quota but require no additional condition or pending slot.
Observe Retry-After on 429. Receipt identities and condition sequence history have
no automatic expiry. A future retention policy must preserve replay protection
and references from durable evidence. Operators must plan database capacity.

For a disposable local workspace, start Monitoring with the processor enabled
and open the External Alert Ingestion Postman collection. Set serviceId to an
active registered service and userToken to a workspace OWNER or ADMIN token.
Run the collection in order. Creation captures the one-time token for the run.
The first firing, exact duplicate, resolution and subsequent firing should yield
ACCEPTED, DUPLICATE, ACCEPTED and ACCEPTED. Inspect the alert management API
after projection for two distinct episodes with the same condition identity.
The final disable operation retires the remaining firing episode asynchronously.
