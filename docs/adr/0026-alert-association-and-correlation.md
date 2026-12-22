# 0026. Alert association and incident correlation

OP-08.3 extends ADRs 0024–0025. Incident owns associations and timeline
evidence. Monitoring remains authoritative for alert ownership and live state.

## Manual contracts

Use port 8083 directly until OP-08.4. Both routes require RS256 validation,
a live Identity session and an active workspace. Organization and user IDs
come from the verified token.

* GET /api/v1/incidents/{id}/alerts is available to OWNER, ADMIN, ENGINEER
  and VIEWER. It returns items, page, size and hasNext, ordered by linkedAt
  then UUID ascending. Page defaults to 0 (0–1000), size to 20 (1–100).
  A tenant-scoped query reads one extra row for hasNext without Monitoring calls.
* POST /api/v1/incidents/{id}/alerts accepts only `{"alertId":"<uuid>"}` from
  OWNER, ADMIN and ENGINEER. Both 201 (new) and 200 (same link) return id,
  incidentId, alertId, serviceId, linkedAt and linkedBy. GET items have the
  same fields. linkedBy is null for system links. These stored references
  carry no live severity or status.
* A missing or foreign incident or alert returns 404. An episode owned by
  another incident returns 409 without revealing the owner. A resolved
  incident accepts no new links, but an identical retry can read its link.
  No unlink or reassignment operation exists. Explicit links can bring
  multiple services into a manual incident without changing severity or state.

## Monitoring boundary

Set INCIDENT_MONITORING_URL to a fixed origin, default http://localhost:8082.
Use HTTPS except for loopback with local-dev. An insecure origin outside that
exception disables association writes. Configure Identity as in ADR 0025.

Check incident visibility first. For each POST, including replays, forward the
caller's bearer token to GET /api/v1/alerts/{alertId} without cookies or service
credentials. Monitoring independently authorizes the active workspace and scopes
its lookup to that tenant. Detail exposes top-level id and serviceId. Require
canonical UUIDs and matching episode identity. Accept historical resolved alerts.
Use two-second connect and read timeouts, no redirects and a 64 KiB response
limit. Map upstream 401 to 401, 403/404 to 404, and unavailable or invalid
responses to sanitized 503. No cross-database queries or foreign keys exist.

Validation runs before the write transaction. An episode can change state
immediately after validation. There is no distributed transaction. A link is
historical evidence, independent of subsequent recovery or acknowledgement.

## Internal opening policy

AlertCorrelation.correlate accepts only the internal AlertOpening type with
event, organization, episode and service UUIDs, severity, title, source and
occurrence time. No HTTP endpoint or live consumer invokes it. The type alone
does not authenticate a producer. OP-11 must establish trusted delivery,
event ordering, processed-event deduplication and Kafka replay rules.

First return any existing tenant/episode owner, including a manual or resolved
incident. Otherwise reuse only a non-resolved ALERT_CORRELATION incident for
the exact organization and service. Time proximity is irrelevant. A new group
starts OPEN at processing time with the alert title and a description derived
from the episode, source and original timestamp. Delayed openings document
historical evidence and do not prove the alert is still firing. No root cause,
impact or recovery is inferred.

INFO maps to LOW. LOW, MEDIUM, HIGH and CRITICAL retain their names, in
ascending order. Only a newly linked opening can automatically increase
severity. A lower level never downgrades it. Record INCIDENT_CREATED for a
new group, SEVERITY_CHANGED for an escalation and ALERT_LINKED for each new
link. Automatic events use SYSTEM without a human ID. Manual links use USER.
The event ID and time appear in automatic link evidence. Idempotency is by
organization and episode, not by event ID. Resolution never reopens an old
group. A new episode can start a new group after resolution.

## PostgreSQL consistency

V3 adds correlation_service_id. It is null for manual rows and required for
ALERT_CORRELATION. V1 and V2 are unchanged. The supported upgrade starts
with manual incidents because OP-08.2 did not create automatic rows. Any
out-of-band automatic rows would need verified service identities before
migration. The partial unique index incidents_active_correlation covers
(organization_id, correlation_service_id) for non-resolved automatic rows only.

1. Do remote work once, outside the lock. Start a fresh local transaction.
   Manual writes lock the tenant/incident row and check existing ownership
   before rejecting a new link on a resolved incident. Correlation first
   checks episode ownership, locks the active group if present, then checks
   episode ownership again after any wait.
2. Lock at most one incident row before inserting child records. If no group
   exists, concurrent creators compete on the partial index. Different
   service groups have no shared application lock. The V1 unique key on
   (organization_id, alert_id) arbitrates every link, including competing
   manual and automatic writes.
3. Commit the incident, any severity change, link and timeline together.
   Roll back the entire attempt on failure. Only PostgreSQL unique violations
   (23505) restart the decision, with at most three total REQUIRES_NEW
   attempts. Re-read the winner after rollback. A lost race cannot leave
   an empty group, duplicate event or partial escalation. Other failures
   propagate immediately and exhausted retries fail closed.

## Verification

Run `./mvnw -B -ntp -pl services/incident-service -am clean verify` with Docker.
Tests use disposable PostgreSQL, controlled Identity and Monitoring responses,
and a separate V2 upgrade schema. For the [Incident Management collection](../postman/OpsPilot-Incident-Management.postman_collection.json)
use ADR 0025 variables plus alertId and secondAlertId for two distinct unlinked
episodes visible to the writer. Run in order in an isolated workspace. Each
run persists a link, so use fresh unlinked episodes on subsequent runs.
