# 0027. Incident management through Gateway

OP-08.4 extends ADRs 0023–0026. Use Gateway at http://localhost:8080 for
local clients. GATEWAY_INCIDENT_URL selects a fixed Incident origin, default
http://localhost:8083. Direct port 8083 is for private diagnostics. The
[Incident Management collection](../postman/OpsPilot-Incident-Management.postman_collection.json)
defaults to Gateway and keeps the same 29 requests and inputs.

## Public allowlist

| Path | Methods |
| --- | --- |
| /api/v1/incidents | GET, POST |
| /api/v1/incidents/{id} | GET, PATCH |
| /api/v1/incidents/{id}/status | PATCH |
| /api/v1/incidents/{id}/assignment | PUT |
| /api/v1/incidents/{id}/timeline | GET |
| /api/v1/incidents/{id}/notes | POST |
| /api/v1/incidents/{id}/alerts | GET, POST |

The shared classifier matches the exact method and path with canonical UUID
segments. Encoded path aliases, extra segments and unsupported methods are
denied. Query encoding and request bodies pass through. Allowed frontend
origins can preflight PATCH and PUT and read Location. A relative creation
Location resolves against Gateway without revealing the private upstream.
No internal validation, correlation or additional Actuator routes are exposed.

## Security and service boundaries

Gateway verifies RS256 signatures and claims, applies the shared Redis user
quota, validates live sessions through Identity and requires an active
workspace. The original bearer token goes to Incident. Gateway strips cookies,
CSRF headers and spoofable identity and service headers. Incident independently
authenticates and checks live workspace membership, role and tenant ownership.
OWNER, ADMIN and ENGINEER can write. VIEWER can read only. Foreign and missing
incidents return 404. Machine webhook authentication stays on the exact
Monitoring delivery route described in ADR 0023.

Gateway uses only its own Identity credential. Configure the distinct
IDENTITY_INCIDENT_SERVICE_TOKEN exclusively on Identity and Incident.
Incident calls Identity privately for session and assignee validation and
uses the caller bearer token directly against Monitoring for alert ownership.
These calls never traverse public Gateway routes.

## Failures and deployment

Existing ingress body and header limits, correlation IDs, diagnostic redaction,
connection and response timeouts apply. Preserve downstream ProblemDetail,
status, WWW-Authenticate and Retry-After. Unavailable authorization or Redis
fails closed. Transport failures return sanitized 502 and timeouts 504.
No automatic mutation retries. A timeout can follow a committed write, so
check incident state before repeating a manual creation.

Local HTTP upstreams require local-dev and loopback. Deployed environments
require HTTPS upstreams, private downstream networking, trusted ingress and
secure credential distribution. Local verification does not establish hosted
CI, deployment networking or TLS behavior.

Correlation remains an internal opening handler. OP-11 must provide trusted
delivery, transactional outbox, replay and ordering semantics. Neither
Gateway acceptance nor alert recovery triggers automatic incident creation
or resolution here.

## Local verification on 2026-12-22

The Gateway-only clean verify build passed 35 tests with controlled upstreams
and disposable Redis. A separate run used all four packaged applications on
8080–8083 with temporary keys, distinct credentials and disposable PostgreSQL
and Redis. Engineer and viewer memberships were seeded in the isolated Identity
database after registration. The workflow checked 34 Gateway HTTP statuses
including setup and polling. It exercised all ten routes, an external webhook
projected by Monitoring, one link and one replay with a single evidence entry,
resolution, viewer denial, foreign-tenant isolation and stale workspace rejection.
Internal correlation remains covered by the earlier OP-08.3 PostgreSQL tests.
