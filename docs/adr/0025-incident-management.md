# 0025. Incident lifecycle and management APIs

OP-08.2 extends ADR 0024. Incident owns incident state and history. Flyway V2
only extends the timeline event constraint with INCIDENT_UPDATED. V1 is unchanged.

## Deployment and trust

Use Incident directly on port 8083 until OP-08.4. Keep the service private and
terminate HTTPS in deployed environments. For local use, provision as in ADR
0024. Generate one new random value with `openssl rand -hex 32` and supply it
as IDENTITY_INCIDENT_SERVICE_TOKEN to **both** Identity and Incident. Never use
the Gateway or Monitoring token. Restart Identity with its existing database,
signing and Redis configuration and the new token. For localhost HTTP only,
activate local-dev on both processes. With Incident database credentials and the
shared credential already exported, run from the root

```sh
export INCIDENT_IDENTITY_URL=http://localhost:8081
SPRING_PROFILES_ACTIVE=local-dev java -Xmx384m -jar services/incident-service/target/incident-service-0.0.1-SNAPSHOT.jar
```

Identity defaults to localhost port 8081. Incident requires HTTPS for a configured
Identity origin except local-dev loopback. Redirects are disabled and connect
and read timeouts are two seconds each. Missing credentials disable protected
operations. Health and its probes remain public.

Incident validates RS256 through Identity JWKS, issuer (IDENTITY_JWT_ISSUER),
audience (IDENTITY_JWT_AUDIENCE), timestamps, subject, session, token ID and
paired workspace/role claims. Every authenticated API request also requires live
Identity session, membership, active workspace and role validation through
POST /internal/v1/identity/sessions/validate. Only verified sub and org_id
supply actor and tenant. Cookies and forwarded identity headers confer no access.

OWNER, ADMIN, ENGINEER and VIEWER may read. Only OWNER, ADMIN and ENGINEER may
write. Invalid or revoked tokens return 401, insufficient access or no workspace
403, missing and foreign incidents the same 404, invalid input 400, conflicting
state 409 and unavailable authorization 503. Errors use sanitized ProblemDetail.

## HTTP contracts

Use Authorization Bearer with an activated workspace access token. Send JSON
for writes. All paths below are relative to /api/v1/incidents.

| Method and path | Request | Success |
| --- | --- | --- |
| POST / (collection root without trailing slash) | title, severity, optional description | 201 incident and relative Location |
| GET collection root | Filters and page parameters | 200 incident page |
| GET /{id} | UUID | 200 incident |
| PATCH /{id} | Any subset of title, description, severity, rootCause | 200 incident |
| PATCH /{id}/status | status, resolutionSummary and rootCause for resolution | 200 incident |
| PUT /{id}/assignment | assignedTo as user UUID or explicit null | 200 incident |
| GET /{id}/timeline | Page parameters | 200 event page |
| POST /{id}/notes | message | 201 event |

Titles are nonblank up to 200 characters. Description, rootCause and
resolutionSummary allow 4,000 each. Omitted PATCH fields are preserved. Explicit
null clears description or rootCause. Server fields and numeric enums are rejected.
Messages are nonblank plain text up to 2,000 characters. Render as text, never
as executable markup. Incident views include identifiers, metadata, source,
status, assignment, creator, timestamps, resolution fields and version.
Event views contain id, incidentId, eventType, actorType, actorId, message,
occurredAt and createdAt. There is no event edit or delete endpoint.

Pages return items, page, size and hasNext. Page is zero-based (0–1000) and
size defaults to 20 (1–100). Fetch one extra row to detect a next page. Combine
status, severity, source, assignedTo, search (case-insensitive literal substring
of title or description, up to 200 characters), openedFrom inclusive and
openedTo exclusive (ISO instants). Sort incidents by openedAt and UUID descending
and events by occurredAt and UUID ascending. Offset pages can shift across writes.

## Lifecycle and consistency

Manual creation derives UUID, workspace, creator and times on the server and
writes OPEN, MANUAL and INCIDENT_CREATED atomically. POST has no idempotency
key. Check for a committed incident before retrying after an ambiguous outcome.

| Current | Allowed destinations |
| --- | --- |
| OPEN | INVESTIGATING, MITIGATED, RESOLVED |
| INVESTIGATING | MITIGATED, RESOLVED |
| MITIGATED | RESOLVED |
| RESOLVED | None |

Set only the destination timestamp and retain prior milestones. First resolution
requires a nonblank summary and permits an optional root cause. Never infer one.
A repeated status without conflicting metadata returns current state. Resolved
incidents reject edits and assignment, but accept historical notes. Alert recovery
and acknowledgement have no effect on incident state or assignment.

Each write to an existing incident rereads it under a tenant-scoped pessimistic
write lock. Hibernate version protection remains active. Append USER evidence
within the same transaction, rolling back on any failure. Metadata changes record
INCIDENT_UPDATED with field names, severity changes SEVERITY_CHANGED, transitions
STATUS_CHANGED or INCIDENT_RESOLVED, assignment ASSIGNED or UNASSIGNED, and
notes NOTE_ADDED. No-op edits, assignments and transitions add no events.
Notes leave incident state unchanged.

For non-null assignment, after a tenant-scoped existence and terminal check,
Incident calls POST /internal/v1/identity/incident-assignees/validate?userId={uuid}
outside a transaction. Both internal calls send the caller bearer token and
X-OpsPilot-Service-Credential. The Incident credential cannot assert client IP.
The eligibility endpoint accepts only this service credential and a live writer
workspace. Identity derives the tenant from the token and checks a single active
user with OWNER, ADMIN or ENGINEER membership. It returns 204 or 422 without
roster data. Incident maps 422 to 400, 401 to 401 and other failures to 503.
Unassignment needs only caller validation. Recheck terminal state and current
assignment under lock after validation. If resolution committed first, assignment
fails with 409. Membership can change after the remote check. There is no
distributed transaction or automatic reassignment on subsequent membership loss.

## Verification

Run the Incident and Identity module clean verify builds separately with Docker.
The Incident suite uses disposable PostgreSQL, signed JWTs and controlled HTTP
Identity responses. Identity tests use disposable PostgreSQL and Redis. Import
[Incident Management](../postman/OpsPilot-Incident-Management.postman_collection.json)
and supply accessToken, viewerToken, foreignToken, assigneeId and viewerId in a
private environment. Run in order in an isolated workspace. The collection
creates and resolves a real incident and saves its ID for subsequent requests.
