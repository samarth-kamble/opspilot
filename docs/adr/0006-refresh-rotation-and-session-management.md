# ADR 0006: Refresh rotation, reuse detection and session management (OP-05.4)

- Date: 2026-12-10
- Status: Accepted
- Extends ADR 0005; supersedes its lack of refresh/logout and Identity session revocation enforcement.

## API contracts

| Endpoint | Authentication | Success |
| --- | --- | --- |
| POST /api/v1/auth/refresh | HttpOnly refresh cookie, exact allowed Origin, X-OpsPilot-CSRF: 1, application/json | 200: accessToken, tokenType, expiresIn, user; replacement cookie |
| POST /api/v1/auth/logout | Same cookie-request protections; missing/unknown cookie is accepted | 204; matching cookie cleared |
| POST /api/v1/auth/logout-all | Valid, active-session Bearer JWT | 204; every family of the JWT subject revoked; caller cookie cleared |
| GET /api/v1/auth/sessions | Valid, active-session Bearer JWT | 200 array of active logical sessions |
| DELETE /api/v1/auth/sessions/{id} | Valid, active-session Bearer JWT | 204 for an owned family; 404 for nonexistent/foreign families |

Session metadata contains only id (family UUID), userAgent, ipAddress, createdAt
(first family record) and expiresAt. Listing uses the current record's bounded
metadata, groups family history in the database and excludes expired/revoked
families. No user ID parameter is accepted as an authority: JWT sub selects the
owner. Rotated rows never appear as duplicate devices. A caller can revoke its
current family, immediately losing protected access. That DELETE does not alter
another device's cookies; a later failed refresh clears the stale local cookie.

All authentication responses are no-store. Generic 401 refresh failures clear the
refresh cookie. Redis 429/503 and unexpected 500 failures preserve the current
cookie for retry; no replacement credential is issued on those paths. Logout is
idempotent even for missing, expired or already revoked cookie values. Refresh and
cookie logout intentionally ignore Authorization headers so stale/expired access
tokens cannot interfere. Administrative endpoints still require a valid Bearer.

## Minimal schema extension and logical identity

Existing expires_at can serve as the absolute deadline, and family_id already
identifies the logical session. No additional lifetime/family table is needed.
However, revoked_at alone cannot distinguish a rotated token from one explicitly
revoked by logout. New migration V4 adds nullable rotated_at with a check requiring
revoked_at when rotated_at is set. A partial unique index on family_id where
revoked_at IS NULL prevents more than one unrevoked refresh record per family.
Previously applied V1–V3 and provisioning scripts are unchanged.

On new login, JWT sid is now the family UUID. Every refresh preserves it, while
jti and physical session row IDs change. Revocation checks also support OP-05.3
JWTs whose sid is the original row UUID, resolving the row to its owned family.
Ordinary rotation does not revoke already-issued access tokens within an active
family. Logout, reuse detection and absolute expiry invalidate them at Identity's
request boundary. All bearer-authenticated Identity requests check both current
family state and active user status after cryptographic JWT validation.

This database check is not automatically inherited by a future gateway or other
services. Those services must implement authoritative revocation enforcement if
immediate invalidation is required; signature verification alone permits access
until JWT expiry. No gateway routing or distributed revocation cache is added.

## Atomic rotation and reuse

Refresh hashes the bounded opaque cookie and looks up only its owner ID before
acquiring a PostgreSQL pessimistic write lock on the user row. It then loads fresh
session state, avoiding a stale entity cached while another request commits.
Login's session insert, refresh, logout, logout-all and session revocation use the
same per-user lock, serializing session writes and preventing logout/rotation races.
This intentionally serializes all families for one user; there are no long-running
network calls or password hashing inside the session mutation critical section.

An eligible token must be unrevoked, unrotated, unexpired and owned by an active
user. The transaction marks it revoked and rotated, flushes it to release the
unique-index slot, generates a fresh 256-bit opaque token, inserts only its SHA-256
digest in a replacement row and signs an RS256 access token. The replacement
inherits family_id, user_id, active_organization_id and the original expires_at.
Its cookie Max-Age uses only remaining lifetime. Access-token expiry is capped at
the absolute deadline, so repeated refresh cannot extend the logical session.

If a rotated token is presented again, revoke every remaining unrevoked record in
its family. The deliberate InvalidRefreshTokenException is excluded from transaction
rollback so this revocation commits before returning 401. Unexpected database or
signing failures still roll back both old-token retirement and replacement insert.
Inactive-user refresh also revokes the affected family before returning 401.
Explicitly logged-out current tokens are rejected, never replaced.

Concurrency uses strict reuse detection with no grace window: two requests using
one token serialize to one replacement and one 401 that revokes the entire family,
including the first request's replacement. The winner may receive 200, but its
credentials are then unusable. The future frontend MUST coordinate refresh in a
single-flight operation across callers and browser tabs. A network-lost refresh
response retried with the old cookie can also require re-login. Silent retry or
multiple parallel refresh calls are not safe under this deliberate policy.

History is retained for reuse detection and legacy SID resolution. Cleanup is not
implemented. A future retention job must preserve consumed token hashes through
the absolute family lifetime; it must not delete replay evidence prematurely.

## Cookie, Origin and CSRF protections

Refresh/logout keep the existing HttpOnly, SameSite=Strict, host-only cookie,
Path=/api/v1/auth and Secure outside the explicit local-dev profile. Replacement
and clearing use one factory, matching name/path/domain/security attributes.
Refresh cookies are never returned in JSON or accepted from request body/query.
Forwarded headers remain disabled; metadata uses only socket IP and bounded UA.

Cookie operations require all of:

- Exactly one Origin header matching an explicitly configured origin, including
  scheme and port; wildcard, opaque/null or lookalike origins are not accepted.
- X-OpsPilot-CSRF: 1, a required non-simple request header.
- Content-Type application/json; cross-site Sec-Fetch-Site requests are rejected.
- Restricted credentialed CORS for only configured origins, methods and headers.

The header is a non-simple-request marker, not a secret synchronizer token.
Browser custom-header requests require CORS preflight; exact Origin validation,
restricted CORS and SameSite cookies form the CSRF defense. Missing Origin also
fails closed for native clients, which must send the documented header explicitly.
See the [OWASP CSRF guidance](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html).

A security filter applies these checks before CORS/CSRF dispatch and emits generic
403 ProblemDetail for rejected cookie operations. Only these checked cookie routes,
the existing credential routes and Bearer-only session mutations are excluded from
Spring's synchronizer-token check. CSRF remains enabled for other routes; security
is not globally disabled. No CSRF-bootstrap endpoint or extra dependency is needed.
The trusted frontend must be same-site for SameSite=Strict cookie delivery.

## Bounded refresh abuse protection

Use the existing atomic Redis counter/TTL script with a separate refresh namespace.
Defaults: 20 requests per token digest and 60 per trusted IP per one-minute fixed
window. The IP bound spans rotations; token counters are independent. Missing and
invalid cookies still consume bounded limiter capacity. Counters do not extend
windows or create permanent lockouts. Redis errors fail closed with 503 and
Retry-After: 5; limits return 429 with Retry-After. Database/session state is untouched
when the limiter rejects a request. Cookie protection is checked before Redis.
Login and future gateway limits remain separate. No raw cookies or hashes are logged.

New environment settings in .env.example:

```text
IDENTITY_AUTH_ALLOWED_ORIGINS=http://localhost:3000
IDENTITY_REFRESH_TOKEN_LIMIT=20
IDENTITY_REFRESH_IP_LIMIT=60
IDENTITY_REFRESH_RATE_WINDOW=1m
```

Allowed origins may be comma-separated exact origins; deploy with explicit HTTPS
origins and never enable local-dev outside local HTTP development. Existing database,
Redis, signing-key, issuer/audience and lifetime configuration remains required.

## Manual local verification

Run the service using the key/environment instructions in ADR 0005. For local HTTP,
explicitly select local-dev and the allowed Origin above. Use an already registered
disposable development account. Keep response files/cookie jars private:

```sh
umask 077
curl --fail-with-body -sS -c /tmp/opspilot-cookies.txt -o /tmp/opspilot-login.json \
  http://localhost:8081/api/v1/auth/login -H 'Content-Type: application/json' \
  --data-binary @- <<'JSON'
{"email":"test-user@example.com","password":"Example-only-passphrase-123!"}
JSON

curl --fail-with-body -sS -b /tmp/opspilot-cookies.txt -c /tmp/opspilot-cookies.txt \
  -o /tmp/opspilot-refresh.json -X POST http://localhost:8081/api/v1/auth/refresh \
  -H 'Origin: http://localhost:3000' -H 'X-OpsPilot-CSRF: 1' -H 'Content-Type: application/json'

OPSPILOT_ACCESS_TOKEN=$(node -p 'JSON.parse(require("node:fs").readFileSync("/tmp/opspilot-refresh.json", "utf8")).accessToken')
curl --fail-with-body -sS -o /tmp/opspilot-sessions.json \
  http://localhost:8081/api/v1/auth/sessions -H "Authorization: Bearer $OPSPILOT_ACCESS_TOKEN"
```

Choose a logout/revocation flow; re-login between flows because they invalidate
access. To revoke a listed logical session:

```sh
OPSPILOT_FAMILY_ID=$(node -p 'JSON.parse(require("node:fs").readFileSync("/tmp/opspilot-sessions.json", "utf8"))[0].id')
curl -i -X DELETE "http://localhost:8081/api/v1/auth/sessions/$OPSPILOT_FAMILY_ID" \
  -H "Authorization: Bearer $OPSPILOT_ACCESS_TOKEN"
```

Alternatively, revoke every session using a currently valid access token:

```sh
curl -i -X POST http://localhost:8081/api/v1/auth/logout-all \
  -H "Authorization: Bearer $OPSPILOT_ACCESS_TOKEN"
```

Cookie logout can be repeated, returning 204 and clearing the cookie each time:

```sh
curl -i -X POST -b /tmp/opspilot-cookies.txt -c /tmp/opspilot-cookies.txt \
  http://localhost:8081/api/v1/auth/logout \
  -H 'Origin: http://localhost:3000' -H 'X-OpsPilot-CSRF: 1' -H 'Content-Type: application/json'
```

Do not log/commit the private response files, cookies or shell token values. To
check replay detection deliberately, retain the first cookie in a private copy,
refresh once, then replay that original cookie: expect 401 and family invalidation.

## Verified results

On 2026-12-10, `./mvnw -B -ntp -pl services/identity-service -am clean verify`
passed 47 tests with zero failures/errors/skips and produced the executable JAR:
31 existing unit/integration tests plus 16 session-lifecycle integration tests.
Tests use the existing disposable PostgreSQL 17 and Redis 8 fixtures and ephemeral
RSA keys. No persistent database, volumes, application dependencies or unrelated
services were modified. V1–V3 migrations and provisioning scripts remain unchanged.

Coverage includes rotation/hash-only storage, stable and legacy SIDs, safe grouped
metadata, unknown/expired/revoked tokens, inactive users, replay revocation committed
on error, concurrent refresh, signing-failure rollback, absolute cookie/JWT expiry,
idempotent logout, logout-all, own/foreign session revocation, revoked access-token
rejection, CSRF/Origin/CORS, stale Authorization headers, refresh rate limits,
Redis failure and the partial unique index. Prior health, registration, login,
JWT validation and persistence tests still pass with intentional V4/SID expectations.

The first full run passed 46 tests. Final review added the stale-Authorization
regression case and explicit cookie-only bearer resolution; the final run passed
47. Git whitespace/scope checks passed. Hosted CI was not executed. Existing
Mockito dynamic-agent and Tomcat socket-close test-shutdown messages remain
non-failing. Cleanup/retention, gateway/downstream revocation enforcement, OAuth,
organization management and RBAC remain outside this task.
