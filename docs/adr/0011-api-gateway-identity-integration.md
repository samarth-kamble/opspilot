# ADR 0011: Secured Identity integration through the reactive API Gateway

Status: Accepted. Scope: OP-05.7 only.

## Decision and boundaries

The existing reactive Gateway listens on port 8080 and forwards only explicit
method/path contracts for the Identity API, OAuth callbacks and JWKS. Identity
retains its own authentication and authorization. No other service is routed.
The three public health paths describe the Gateway itself; direct Identity health
is a private operational diagnostic. Unknown paths/methods, private APIs and
other Actuator endpoints are denied. Paths, encoded query values, redirect
locations, downstream errors/Retry-After and multiple Set-Cookie values are
preserved. Requests are not retried, including transport-level retries.

Gateway uses the Boot-managed reactive OAuth2 Resource Server and Redis starters;
existing Java, Spring Boot, Cloud, AI and dependency-management versions stay
unchanged. Native Netty, reactive Redis and WebClient perform network I/O without
blocking the event loop. Request bodies are bounded before forwarding.

## JWT and immediate revocation

RS256 verification uses Identity's JWKS and the same issuer/audience settings.
Validation includes signature, timestamps with 30-second skew, UUID sub/sid/jti,
iat/exp ordering and paired valid org_id/role claims. Public-key caching is
permitted; positive session/tenant authorization decisions are never cached.

Every request carrying an accepted Bearer JWT calls the private
`POST /internal/v1/identity/sessions/validate` with that original token and
`X-OpsPilot-Service-Credential`. Identity requires both the service credential
and a valid JWT, then reuses its existing live user/session/organization/role
checks. Success returns 204 with no user data. Revoked sessions or stale tenant
claims return 401; unavailable validation, invalid service authentication or Redis
return 503, never a bypass. Identity repeats authorization for the forwarded API
request. This is defense in depth, not a distributed transaction: state can change
between the gateway check and downstream check.

`IDENTITY_GATEWAY_SERVICE_TOKEN` is a shared random external credential, 32–256
characters. Generate with `openssl rand -hex 32`; export the same value to both
applications. Empty credentials disable Identity's private integration and prevent
Gateway startup. Comparisons are constant-time. Never send this value to clients,
Postman or logs. Service credentials alone cannot authorize a user API request.
No database schema changes are needed.

Gateway strips client-supplied Forwarded/X-Forwarded, internal, OpsPilot identity,
user, tenant and role metadata before adding its own service credential and
socket-peer `X-OpsPilot-Client-IP`. Identity accepts that IP only after service
authentication. It is used for existing abuse counters and session metadata,
never as user/tenant authorization evidence. Arbitrary forwarded IPs are ignored.
Gateway is the direct trusted edge in this milestone: deploying behind another
proxy requires a reviewed trusted-proxy policy; otherwise rate limits identify
the proxy rather than end users.

## Rate limits and HTTP protections

Independent atomic Redis fixed-window counters default to public authentication
60/IP/minute, authenticated requests 120/user/minute, OAuth initiation
20/IP/minute and JWKS 60/IP/minute. Authenticated OAuth initiation also consumes
its IP quota. Invalid public attempts count too. Keys contain SHA-256 identifiers,
not raw email/token values. Redis creates and expires counters atomically; an
exceeded quota returns ProblemDetail 429 and Retry-After. Redis errors return
ProblemDetail 503/Retry-After 5. Existing Identity-specific limits remain active.
Application health does not consume these counters.

Set `GATEWAY_ALLOWED_ORIGINS` and `IDENTITY_AUTH_ALLOWED_ORIGINS` to matching exact
frontend origins. Credentialed CORS permits configured origins, supported methods and
Authorization/Content-Type/X-OpsPilot-CSRF/X-Correlation-ID headers. Valid preflight
is local to Gateway. Duplicate upstream CORS origin/credentials are deduplicated.
Cookie refresh/logout/OAuth exchange ignore Authorization and require exact Origin,
JSON, X-OpsPilot-CSRF:1 and non-cross-site fetch metadata. OAuth mutations preserve
the same protections. Gateway does not create a web session or synchronizer CSRF
token; its ingress checks protect cookie mutations. Identity's existing CSRF and
Origin filters remain enabled and provide the second boundary.

Correlation IDs are generated or accepted as 1–64 safe ASCII characters, propagated
and returned on gateway responses. Invalid/ambiguous values are rejected. Gateway
ProblemDetails contain sanitized details, status, path without query, correlation
ID and no-store; upstream errors retain their original contract. Defaults:
64 KiB request body, 8 KiB aggregate application header budget, 16 KiB server and
upstream parser caps, 2-second connect/validation timeouts, 30-second proxy response
timeout. Parser-level malformed/overlarge HTTP headers can be rejected by Netty
before the ProblemDetail filter runs. Limits are configurable within bounded ranges.

## OAuth and local configuration

Register these exact local provider redirect URLs:

- Google: `http://localhost:8080/api/v1/auth/oauth/google/callback`
- GitHub: `http://localhost:8080/api/v1/auth/oauth/github/callback`

Both providers remain independently disabled by default. Existing state, PKCE,
nonce, browser binding, one-use exchanges, linking and refresh cookies remain
Identity responsibilities. The callback redirects only to the configured frontend
fragment; no access/refresh tokens are placed in redirect URLs. Existing explicit
callback environment variables override defaults; update local overrides that
still reference port 8081. Frontend completion remains
`http://localhost:3000/oauth/callback`. Issuer remains independently configurable
(default `http://localhost:8081`) and must match both applications; the issuer need
not equal the callback origin.

Local applications use `SPRING_PROFILES_ACTIVE=local-dev`, external signing keys,
the existing provisioned Identity database and Redis. Gateway upstream/JWKS default
to localhost:8081. Mailpit/Postman UI defaults to localhost:18025. Gateway settings
and the shared credential placeholder are listed in `.env.example`. Do not enable
local-dev in production. No live provider credentials are needed by automated tests.

## Production requirements and limitations

Expose only Gateway publicly. Bind Identity and its private validation endpoint to
a private network, firewall direct client access, and require HTTPS plus mTLS
between services. Gateway rejects HTTP upstream/JWKS outside explicit local-dev
loopback; Identity requires TLS for authenticated service calls outside local-dev.
Application TLS, certificate issuance/rotation, client certificate verification,
network policy and shared-credential rotation are deployment tasks; this milestone
does not deploy or claim mTLS. TLS termination directly before Identity requires a
reviewed authenticated transport configuration; untrusted forwarded-proto headers
are not accepted as proof of TLS. Protect Redis and use authenticated/encrypted
connections in deployed environments. Never expose internal endpoints merely
because their shared secret is configured.

Future downstream services must enforce session and membership revocation and
scope their own database queries to tenants. Unsigned propagated identity headers
are never authorization proof. Horizontal Gateway replicas must share Redis and
matching security configuration. No authorization bypass, positive cache, routing
to other services or retry grace is introduced.

## Validation

Run `./mvnw -B -ntp -pl services/api-gateway,services/identity-service -am clean verify`
with Docker available, then `git diff --check`. Disposable Redis and PostgreSQL
cover current Identity state; gateway tests use signed JWTs and a controlled HTTP
Identity stub. OAuth provider fixtures never contact real providers. Actual build,
Postman and live smoke results are recorded in AGENTS.md after execution.
