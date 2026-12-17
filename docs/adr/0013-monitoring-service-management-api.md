# ADR 0013 — Monitoring service management API (OP-06.2)

- Date: 2026-12-14
- Status: Accepted

## Boundary and authorization

Monitoring independently verifies RS256 tokens against the public Identity JWKS.
It checks issuer, audience, expiry, timestamps, UUID user/session/token identifiers
and paired organization and role claims. A selected organization is required.
Monitoring calls the existing private Identity session validation endpoint for
each authenticated application request and applies its own method and role rules.
Identity's live checks reject revoked sessions, inactive users and stale membership
or role claims. Monitoring never caches authorization decisions. Identity's user
rejection returns 401. Missing configuration or unavailable authorization returns
503. Client identity and tenant headers carry no authority.

Set `IDENTITY_MONITORING_SERVICE_TOKEN` to the same high-entropy secret in Identity
and Monitoring, distinct from the Gateway credential. Identity accepts the
Monitoring credential solely for POST session validation with a valid Bearer
token. The credential does not allow client-IP overrides or access to other
Identity routes. Use HTTPS and a private network outside local development.
The `local-dev` profile permits HTTP to explicit loopback addresses. Production
must enforce network isolation and service-to-service mTLS at deployment.
`MONITORING_IDENTITY_URL` controls the Identity origin. JWKS and session validation
paths are fixed, use bounded HTTP timeouts and follow no redirects. Set
`IDENTITY_JWT_ISSUER` and `IDENTITY_JWT_AUDIENCE` consistently with Identity.

Monitoring serves port 8082. OP-06.5A routes these contracts through Gateway
on port 8080, as documented in [ADR 0018](0018-gateway-monitoring-integration.md).
The Postman collection defaults to Gateway and requires a tenant-active Bearer token.
Existing Actuator health probes remain available, and unknown application routes
are denied by default.

## Contracts and permissions

All paths are beneath `/api/v1/services`. Responses use dedicated DTOs. List and
history return `items`, zero-based `page`, `size` and `hasNext`.

| Method and path | Success | Roles |
| --- | --- | --- |
| POST `/` | 201 and Location | OWNER, ADMIN, ENGINEER |
| GET `/`, `/{id}` | 200 | All |
| PATCH `/{id}` | 200 | OWNER, ADMIN, ENGINEER |
| DELETE `/{id}` | 204 | OWNER, ADMIN |
| PUT `/{id}/health-check` | 200 | OWNER, ADMIN, ENGINEER |
| GET `/{id}/health-check` | 200 | All |
| POST `/{id}/pause`, `/{id}/resume` | 200 | OWNER, ADMIN, ENGINEER |
| GET `/{id}/health`, `/{id}/health/history` | 200 | All |

Tenant and creator identifiers come from authenticated claims. Cross-tenant IDs
produce the same 404 as missing resources. Registration inserts the service and
UNKNOWN state in one transaction. Slugs are trimmed, lowercased and limited to
hyphen-separated letters and digits. The database unique index resolves
concurrent duplicates with HTTP 409. PATCH leaves omitted fields unchanged and
permits explicit null for description and base URL. Unknown body properties
are rejected.

Listing defaults to active services. `includeInactive=true` includes both active
and inactive rows. Optional `search` matches name or slug case-insensitively.
`environment`, `serviceType` and `status` are optional filters. UUID ordering
makes pagination deterministic. Page size defaults to 20 and is capped at 100.
The maximum zero-based page index is 1000. History accepts inclusive ISO-8601
`from` and `to` bounds, defaults to the last 30 days and caps the range at 90 days.
It sorts by check time and UUID descending and omits raw error messages.

## Configuration lifecycle

Mutations lock the tenant's service row before reading or updating dependent
configuration and state. Active services accept PUT for GET or HEAD settings.
Omitted or null fields retain their current values, and creation applies the
schema defaults with an endpoint URL required. The API restricts intervals to
10–3600 seconds, timeouts to 100–30000 ms and shorter than the interval,
thresholds to 1–10, and ordered HTTP status bounds to 100–599.

Changing the configuration resets observation counters and timestamps, keeps
historical rows, and keeps paused services paused. Enabled new or changed
configurations become due immediately. Pause disables the configuration,
clears its due time and sets PAUSED. A service may be paused before a
configuration exists. Resume requires an active service and valid saved
configuration. Resuming a paused check resets it to UNKNOWN and makes it due
immediately. Repeating a successful pause, resume on an already enabled check,
or deactivation is idempotent. Deactivation disables checks, sets PAUSED and
retains results. Inactive resources remain available to tenant-scoped reads.
Writes incompatible with inactive state return 409. When a V1 service lacks a
state row, reads show its initial state and a lifecycle mutation initializes it
under the service lock. No schema migration is required.

## URL validation and future execution

The storage API accepts absolute HTTP or HTTPS URLs with ASCII DNS names,
rejects all IP literals and ambiguous numeric hosts, rejects local names and
selected metadata hosts, and disallows credentials, fragments, whitespace,
backslashes and malformed authorities. It uses a 2048-character limit. Never put
secrets in URLs or error summaries. Validation performs no DNS or network I/O.

OP-06.3 must validate all resolved IP addresses, prevent DNS rebinding, restrict
redirects and use a controlled development allowlist before making network
requests. Checks in flight must be fenced across configuration changes before
they can update current state. See ADR 0012 for the execution prerequisites.
This milestone introduces no outbound monitoring, scheduling, worker locking,
or alerts.
