# ADR 0018 — Gateway routing and security for Monitoring

## Public contract

Port 8080 is the public entry point for Identity and Monitoring. The Gateway
allowlist identifies the target, method and path of each contract. Monitoring
routes use a distinct fixed origin and keep the original path, query, body and
Bearer token. Responses retain upstream status, content type and application
headers. Registration returns a relative Location that resolves through
Gateway. Allowed frontend origins can read that header on Monitoring routes.

| Methods | Path |
| --- | --- |
| GET, POST | /api/v1/services |
| GET, PATCH, DELETE | /api/v1/services/{id} |
| GET, PUT | /api/v1/services/{id}/health-check |
| POST | /api/v1/services/{id}/pause |
| POST | /api/v1/services/{id}/resume |
| GET | /api/v1/services/{id}/health |
| GET | /api/v1/services/{id}/health/history |

Preflight is handled locally after checking the requested method, path, origin
and headers. Unknown routes and unsupported methods are denied. Ambiguous
paths are rejected before routing. Gateway's own health probes remain local.
Monitoring Actuator, internal APIs and scheduler controls have no route.
The simulator stays on its independent local port 8090.

## Authorization and failure handling

Gateway verifies Identity RS256 tokens and checks the session and current
membership with Identity for each authenticated request. Monitoring additionally
requires a selected workspace. The original Bearer token reaches Monitoring,
which independently verifies it and checks live session state again. Monitoring
owns role, tenant and resource authorization. Gateway strips forwarded IP
and spoofable identity and internal headers. It also removes ambient cookies
and the CSRF header from Monitoring requests. Identity retains its existing
socket-peer and cookie protections.

Use distinct random `IDENTITY_GATEWAY_SERVICE_TOKEN` and
`IDENTITY_MONITORING_SERVICE_TOKEN` values. Both belong in Identity's private
configuration. Gateway uses its credential for allowed Identity calls and
never sends it to Monitoring. Monitoring's credential is scoped to its private
session-validation call. Neither credential is accepted as a client's identity.

Monitoring consumes the existing Redis authenticated per-user quota shared
with Identity. The default is 120 requests per user per 60-second window.
Over-limit responses include HTTP 429 and Retry-After. Redis and live
authorization failures fail closed with HTTP 503. The existing ingress body
and header limits, CORS, correlation IDs and sanitized ProblemDetails apply.
Gateway shares its bounded connect and response timeouts across the upstreams
and disables transport retry and redirect following. A disconnected upstream
returns sanitized HTTP 502 and a response timeout returns HTTP 504. Application
errors from Monitoring pass through, including tenant-scoped 404 and role-based
403. Monitoring sets its existing pagination limits.

## Local startup

Export the dedicated Identity and Monitoring database credentials and the two
distinct service credentials. Identity also needs its RSA private and public PEM
paths through `IDENTITY_JWT_PRIVATE_KEY` and `IDENTITY_JWT_PUBLIC_KEY`. Use the
same issuer and audience across all three applications. The defaults are
`http://localhost:8081` and `opspilot-api`.

```sh
docker compose up -d postgres redis
# Provision dedicated local databases if needed.
sh infrastructure/docker/postgres/provision-identity.sh
sh infrastructure/docker/postgres/provision-monitoring.sh

export SPRING_PROFILES_ACTIVE=local-dev
export GATEWAY_IDENTITY_URL=http://localhost:8081
export GATEWAY_MONITORING_URL=http://localhost:8082
export MONITORING_IDENTITY_URL=http://localhost:8081
```

In three terminals with those environment values, start the applications from
the repository root.

```sh
./mvnw -B -ntp -pl services/identity-service spring-boot:run
./mvnw -B -ntp -pl services/monitoring-service spring-boot:run
./mvnw -B -ntp -pl services/api-gateway spring-boot:run
```

`GATEWAY_JWKS_URL` defaults to the JWKS endpoint at the configured Identity
origin. `GATEWAY_ALLOWED_ORIGINS` defaults to `http://localhost:3000`. Gateway
requires HTTPS upstreams outside the explicit loopback HTTP exception in
`local-dev`. Monitoring scheduling stays disabled by default. To observe
live history against a controlled local target, use the opt-in scheduler and
exact loopback allowlist in the [simulator README](../../tools/service-simulator/README.md).

For verification, build the simulator with the command in that README and
set `OPSPILOT_SIMULATOR_JAR` to its absolute path before running
`./mvnw -B -ntp -pl services/api-gateway,services/identity-service,services/monitoring-service -am clean verify`.
The Postman collection defaults to Gateway. Direct port 8082 is a local
diagnostic option.

Production deployments must keep Identity and Monitoring private, enforce
service-to-service TLS and mTLS, and restrict access to Redis and PostgreSQL.
Deployment networking, certificate management and both tenant scheduling
fairness and cluster-wide execution quotas remain outside this checkpoint.
