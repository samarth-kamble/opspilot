# 0023. Alert management and webhook ingress through Gateway

The public API origin is Gateway port 8080. GATEWAY_MONITORING_URL selects the
fixed Monitoring origin. Alert listing, detail, evidence, acknowledgement and
integration administration reuse the Monitoring JWT route policy in ADR 0018.
Gateway validates the workspace token, live session and user quota. Monitoring
independently verifies the token, tenant, current membership and role. Creation
and rotation stream one-time credentials. Gateway enforces Cache-Control: no-store before committing either response.
Keep request/response body tracing, authorization header logging and caching disabled.

Only POST /api/v1/alert-integrations/{uuid}/events accepts a machine bearer.
Gateway checks the single credential's issued-token syntax and forwards it to
Monitoring. The management routes require a user JWT. A shared route classifier
matches method, literal segments and canonical UUID shape, rejecting percent
encoding on these alert routes. Gateway strips identity headers and cookies.
Monitoring authenticates the token digest against current integration state under
the service lock. Gateway has no integration secret store.

The webhook has two fixed-window Redis quotas, checked in order. The global bucket
defaults to 1200 attempts per GATEWAY_RATE_WINDOW_SECONDS (default 60); the socket
peer bucket defaults to 120. The global admission cap also bounds the number of
peer keys allocated per window. Changing integration IDs or forwarding headers
does not change the peer bucket. Clients behind a shared reverse proxy share
that peer quota. Configure GATEWAY_WEBHOOK_GLOBAL_LIMIT and GATEWAY_WEBHOOK_CLIENT_LIMIT
for the deployment. Redis failures close ingress with 503; quota exhaustion returns
429 and Retry-After. Monitoring's per-integration limits apply independently.

Send unencoded application/json. The smaller of GATEWAY_WEBHOOK_BODY_BYTES
(default and maximum 16384) and GATEWAY_BODY_BYTES bounds the actual buffered
bytes, including streaming requests. Existing header size, timeout, correlation
and no-retry policies apply. Producers retry ambiguous outcomes with the same
event ID. Gateway does not expose scheduler, simulator or internal control routes.

For local verification, use the Identity and Gateway startup configuration in ADR
0018, enable MONITORING_ALERT_PROCESSOR_ENABLED for Monitoring, and follow ADR
0022 using the Gateway base URL. For HTTP-derived episodes also enable
MONITORING_SCHEDULER_ENABLED and follow the simulator's local-dev allowlist setup.
Direct port 8082 is a private diagnostic option. Production deployment must
enforce inbound HTTPS, trusted proxy configuration and private downstream networking.

For future Incident integration, record an alert episode's opened or resolved
lifecycle event in the same transaction as its projected alert mutation, occurrence
evidence and processed marker. A subsequent relay and idempotent consumer can
deliver that committed episode identity to Incident Service. Gateway acceptance
can precede projection and cannot establish an episode transition.
