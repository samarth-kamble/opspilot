# ADR 0035 — Distributed HTTP resilience

Apply local admission and circuit protection at actual remote HTTP boundaries.
The shared http-resilience library uses the Resilience4j circuit breaker
2.4.0 managed by Spring Cloud 2026.0.0 and Micrometer already present in the
applications. The library contains no service implementation or runtime
configuration shared across deployments.

| Caller | Separate boundaries |
| --- | --- |
| Gateway | Identity public forwarding, Monitoring forwarding, Incident forwarding, Identity live validation, Identity JWKS retrieval |
| Monitoring | Identity live validation and Identity JWKS retrieval |
| Incident | Identity live validation, Identity JWKS retrieval, Identity assignee validation and Monitoring alert lookup |

An individual breaker and zero-wait admission budget apply to each boundary
in each process. Thresholds are shared configuration defaults. A stalled
operational route cannot consume the separate live validation allocation.
Cached signing keys remain part of JWT signature verification. Live session
decisions are never cached or bypassed. Existing per-user, public and machine
rate limits still apply before forwarding.

## Defaults and operation

| Variable | Default |
| --- | --- |
| HTTP_RESILIENCE_WINDOW | 20 |
| HTTP_RESILIENCE_MIN_CALLS | 10 |
| HTTP_RESILIENCE_FAILURE_PERCENT | 50 |
| HTTP_RESILIENCE_OPEN_MS | 30000 |
| HTTP_RESILIENCE_HALF_OPEN_CALLS | 3 |
| HTTP_RESILIENCE_SECURITY_CAPACITY | 32 |
| HTTP_RESILIENCE_OPERATION_CAPACITY | 48 |

Windows count completed calls. Upstream 5xx, transport failures and deadlines
count as failures. A business 4xx, including 429, does not count as an
infrastructure failure. Forwarded responses retain their status and headers.
Open-circuit and saturated public Gateway requests return sanitized 503
with Retry-After. Identity validation failures produce the existing
sanitized unavailable response and deny access. No retry is added.

Gateway uses zero-wait permits and releases them on completion, error or
cancellation. The route deadline covers the forwarding chain including the
response writer. It uses the existing Gateway response budget, which defaults
to 30 seconds. Netty retains its connection and upstream response guards.
An uncommitted timed-out exchange can return 504. After downstream response
commit, the exchange can terminate without rewriting its status. Identity
WebClient calls retain the separate validation deadline and bounded JWKS
buffer. Servlet clients retain the existing two-second JDK factory deadlines
and release capacity when the response closes. Monitoring target probes
retain their existing bounded scheduler and secure target deadlines.

Resilience decisions are process-local and reset at restart. The first
requests after the open interval are bounded probes. Choose a capacity
consistent with upstream resources and the number of replicas. Avoid
raising timeouts and limits together during an outage. Circuit and
bulkhead health are visible internally through Micrometer state,
transitions, outcome and duration metrics. Metric tags contain fixed
operations and outcomes only. State values 0, 1 and 2 represent closed, open
and half-open. Actuator exposure remains unchanged.
A failed or cancelled caller has no guarantee that a mutation already
received by an upstream did not commit. Existing event retries and
background processing are independent of this decision.

## Verification

Focused clean verify passed 38 Gateway, 117 Monitoring and 51 Incident
tests. Controlled HTTP fixtures verified that an open Incident route
leaves Monitoring reachable, an open session circuit denies authorization
while public Identity forwarding continues, and an open Monitoring alert
lookup leaves Incident reads available. Gateway tests also exercised
half-open success and failure, cancellation, timeout and mutation no-replay.
