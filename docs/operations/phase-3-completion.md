# OpsPilot Phase 3 completion report

OP-06 through OP-13.2 deliver service monitoring, alert ingestion,
incident management and event-driven correlation, plus local reliability
and security verification. Phase 4 implementation remains outside this
checkpoint.

## Architecture and ownership reviewed

| Boundary | Phase 3 responsibility |
| --- | --- |
| API Gateway | Public HTTP routing, header and origin controls, live Identity validation and rate limiting |
| Identity | Users, credentials, sessions, workspaces and roles in its own PostgreSQL database |
| Monitoring | Service inventory, health observations and leasing, alerts, webhook integrations and the transactional outbox in its own PostgreSQL database |
| Incident | Manual and automatic incidents, assignments, alert links, timeline and inbox in its own PostgreSQL database |
| PostgreSQL, Redis and Kafka | PostgreSQL holds durable state. Redis enforces security quotas and optionally caches Monitoring metadata. Kafka carries alert lifecycle records and ingestion diagnostics. |
| Next.js | Workspace views use the Gateway API client and scoped client state. |
| Simulator and shared library | The simulator runs independently outside the reactor. The HTTP library supplies resilience and operational helpers without service-specific database access. |
| AI Agent, Recovery and Notification | Foundation applications and health checks |

The reviewed synchronous dependency graph is Gateway to Identity,
Monitoring and Incident, Monitoring to Identity, and Incident to Identity
and Monitoring. Monitoring to Incident lifecycle delivery is asynchronous
through Kafka. No direct cross-service database reads or circular synchronous
service dependencies were found in the reviewed paths. The Maven reactor
shares managed versions and the HTTP library.

## Newly executed verification

| Module or check | Result |
| --- | --- |
| Gateway | 38 tests passed |
| Identity | 141 tests passed |
| Monitoring | 126 tests passed |
| Incident | 53 tests passed |
| AI Agent foundation | 2 tests passed |
| Recovery foundation | 1 test passed |
| Notification foundation | 1 test passed |
| Standalone Java simulator | 6 tests passed |
| Next.js tests | 128 tests passed |
| Frontend frozen installation, ESLint and TypeScript | Passed |
| Frontend production build | Webpack passed with genuine Geist assets fetched into a temporary local font cache. The default Turbopack run hit sandbox port binding and network restrictions, and Webpack's direct font fetch failed. No font or application source changed. |
| Postman static review | Five collections, 157 requests and 160 scripts parsed. Postman Runner was not executed. |
| Browser workflow | Attempted once. The browser access host was unavailable. Authenticated browser, theme and responsive checks remain unverified. |

The consolidated production reactor passed 362 tests. The standalone
simulator and frontend passed six and 128 respectively. All results had
zero failures, errors or skips. The reported 492 scenario tests exclude
four foundation tests, for 496 newly executed tests across this checkpoint.
No Ollama inference or paid provider calls were made.

## Packaged service smoke

The focused verification harness ran Gateway, Identity, Monitoring,
Incident and the simulator on loopback with isolated PostgreSQL, Redis,
Kafka topic and group, and temporary credentials. It verified:

- Authenticated workspace creation and activation, plus service registration.
- A simulator outage produced one firing alert, a published outbox event
  and a processed Incident inbox row. One automatic incident was associated
  with the correct alert and service, with system timeline evidence.
- Simulator recovery resolved the alert and added SERVICE_RECOVERED
  evidence while the incident stayed open. A manual command resolved it.
- A missing or revoked token returned 401. A foreign workspace received
  404 for service metadata, alerts and incidents.
- With the optional metadata cache enabled, an authenticated detail read
  created the tenant-scoped key with a measured remaining TTL of 30,702 ms.
  Foreign and anonymous requests were rejected. An update removed the entry
  and the next read returned the new value.

The disposable services and containers were stopped and temporary signing
keys removed. The smoke did not repeat the full fault harness.

## Functional and security review

Fresh test coverage and source review included service management, outbound
HTTP validation and DNS pinning, observation history, leases and fencing;
alert transitions, deduplication, acknowledgements, recovery, webhook
ordering and credential rotation; and incident lifecycle, assignment,
isolation, automatic correlation, association and notes.

The reviewed controls include RS256 validation with issuer, audience and
expiry, refresh rotation and reuse rejection, live session and role
checks, tenant-filtered queries, separate internal credentials, Gateway
header sanitization, explicit CORS and cookie CSRF checks, fail-closed Redis
security limits, credential hashing and redaction, Kafka contract validation,
health-only Actuator exposure and restricted audited recovery. A scoped scan
found no tracked files matching private-key envelopes or common provider
token patterns, and no private-key envelope changes in the inspected Git
history. These pattern checks do not replace comprehensive secret scanning
or production security assurance.

Frontend review covered the Gateway-only client, workspace-scoped queries,
cancellation and private-cache cleanup, role-gated mutations, loading,
empty and error states, confirmed mutation feedback and one-time token
disclosure. The overview uses bounded operational queries and avoids
fabricated aggregate metrics. Unsafe mutations are not automatically
replayed. Browser styling and interaction remain separate verification.

## Previously recorded reliability and cache evidence

The OP-12.3 report verifies broker and Redis interruptions, worker crashes,
lease reclaim, offset preservation, rollback, guarded quarantine recovery
and bounded concurrency. Its local run completed 48 of 48 requests with
six clients, 108 ms p50 and 132 ms p95. The burst measured 61.86 requests/s.
Broker backlog recovery took 15.756 s, and health lease recovery took
45.300 s. Each recovery timing was a single observation. These samples
do not establish production capacity or multi-node failover.

The distributed flow atomically captures outbox events, commits claims
before sending to Kafka and completes publication after acknowledgement.
Incident commits its inbox before acknowledging Kafka, deduplicates event
IDs and commits business effects atomically. Retries, DLT, quarantine and
guarded requeue retain their documented recovery paths. Delivery is
at least once and ordering is partition-local.

The OP-13.1 sample used 48 authenticated requests per mode and four
clients. Cache-disabled PostgreSQL retrievals were 48, with 7.82 ms p50
and 9.82 ms p95. Cache-enabled retrievals were 4, with 44 hits (91.7%),
8.02 ms p50 and 16.06 ms p95. Database retrievals declined and measured
latency increased in that sample. The cache is scoped to the authorized
service detail route. It uses a bounded TTL, typed size-limited values and
post-commit invalidation that invalidates in-flight fill tokens. Failures
fall back to PostgreSQL. Enable it consistently on all Monitoring writers.
At default settings failed invalidation can leave data stale for up to
35 seconds. Identity and Gateway Redis security controls still fail closed.

The fresh consolidated run reproduced 48 versus 4 PostgreSQL retrievals
and 44 hits. Its local disabled p50/p95 were 5.69/8.79 ms and enabled
p50/p95 were 4.94/7.54 ms. The two runs show variable latency and a
consistent reduction in database retrievals.

## Configuration and startup

Use pinned Java 27, the Maven wrapper, Node 24 and the repository pnpm
version. Start PostgreSQL, Redis and Kafka with the local Compose
configuration, provision their service-owned databases and lifecycle
topics with the existing scripts and generate local Identity keys with
infrastructure/scripts/generate-identity-keys.sh. Set database credentials
and distinct internal service credentials from .env.example using private
environment configuration. Start Identity before Gateway, Monitoring and
Incident. Use local-dev only for loopback development. For a smoke run,
use the disposable harness described below. Start the frontend with the
Gateway base URL and the existing pnpm scripts.

Enable Monitoring scheduling, alert projection and Kafka publication,
and Incident Kafka consumption and inbox processing, explicitly for
event-driven workloads. Metadata caching and inbox quarantine are opt-in.
Use the [recovery runbook](event-pipeline-recovery.md) for leases, DLT and
guarded requeue. Keep Kafka source retention and replay limitations in
operator procedures.

```sh
./mvnw -B -ntp -f tools/service-simulator/pom.xml clean verify
OPSPILOT_SIMULATOR_JAR="$PWD/tools/service-simulator/target/service-simulator-0.0.1-SNAPSHOT.jar" \
  ./mvnw -B -ntp clean verify
node tools/reliability/verify.mjs --disposable --phase3-smoke
```

## Remaining assurance work

Production requirements include TLS, credential management and rotation,
database isolation and backups, Redis memory and eviction controls,
network egress restrictions, trusted ingress and proxy configuration,
Kafka ACLs and replicated durable deployment, and telemetry and recovery
access controls. Multi-node failover, sustained load, real OAuth consent,
hosted CI on this revision and Postman Runner remain unverified. Browser
interaction also remains unverified. The code and local evidence support
starting Phase 4, with these checks retained as separate release gates.
