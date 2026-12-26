# OP-12.3 distributed reliability verification

The repeatable entry point is [verify.mjs](../../tools/reliability/verify.mjs).
See the [harness README](../../tools/reliability/README.md) for isolation,
timeouts and cleanup, and the [recovery runbook](event-pipeline-recovery.md)
for operational procedures.

## Environment and methodology

The harness uses packaged Java 27 Gateway, Identity, Monitoring, Incident
and simulator JARs, Node 24 and Docker Desktop on ARM64 macOS. It creates
fresh PostgreSQL 17, Redis 8 and Kafka 4.1.1 containers with loopback port
mappings and no persistent volume mounts. Identity, Monitoring and Incident
have separate databases and application roles on the disposable PostgreSQL
instance. Kafka uses an isolated three-partition topic, DLT and consumer
group. All workspaces and credentials are disposable.

The harness exercises actual scheduled probes, projection, outbox relay,
Kafka receipt and inbox processing. It records whether each scenario uses
a process crash, service outage or a scoped PostgreSQL fault. It observes
state and completion with bounded polling. Timings are local samples and
include polling and infrastructure involved in each measurement. They do
not establish production capacity or a service-level objective.

The harness uses local JMX attachment for the existing Micrometer metrics
and sanitized logs for process stops. It leaves production HTTP Actuator
exposure unchanged. The verification JVMs use two active processors and a
224 MiB maximum heap per process. Gateway's circuit test uses a four-call
window, two minimum calls, one half-open trial and a 3.5-second open window.

## Reused controlled-fixture evidence

No production module changes were needed for the harness. The recorded
module evidence from the previous checkpoints remains relevant:

| Fixture | Previously verified behaviour |
| --- | --- |
| Gateway Resilience and Integration tests | Half-open failure and recovery, bulkhead exhaustion, permit release after cancellation, timeout responses, ProblemDetail compatibility and no mutation replay on disconnect or timeout |
| Monitoring health leases and outbox processing tests | Expired and superseded fences reject late completion, bounded disjoint claims and write failures roll back without losing the original event |
| Incident inbox and business processor tests | A failed receipt does not acknowledge its Kafka record, outbox replay deduplicates, quarantined openings block resolutions and the guarded operator action rejects stale or cross-tenant attempts |

These are controlled fixtures. The live harness uses SIGKILL to observe
abandoned leases and allows a replacement worker to reclaim them. A
terminated JVM cannot issue a stale write, so stale-writer rejection
continues to rely on the existing database fixture.

## Full live run

Run 702f1d80-e24d-465d-b159-925989678eff passed the production processing
and consistency checks below. It used two workspaces and three monitored
services. The healthy load probe targeted two of those services. The
outbox lease was shortened to 15 seconds and its retry cap to three
seconds in the disposable environment. The real health-check lease
remained 45 seconds. Quarantine was enabled with a two-failure threshold.

| Fault or workload | Injection | Observed behaviour |
| --- | --- | --- |
| Broker unavailable | Paused the disposable Kafka container during a simulator outage | Monitoring kept persisting observations and one alert. Its opening remained PENDING after a failed publication, with a retry timestamp and one failed attempt at the first sample. Core REST requests succeeded. |
| Outbox worker crash | SIGKILL after a later active claim was visible in PostgreSQL | The abandoned record stayed pending with its lease. After broker restore the replacement advanced fencing token 2 to 3 and published the same event. The inbox produced one association. |
| Health worker crash | SIGKILL while the simulator held a real health-check request | The original execution created no observation. The replacement observed the service after expiry and advanced fencing token 1 to 2. |
| Redis unavailable | Paused the isolated Redis container | Gateway quota enforcement and direct Identity login both returned 503. Protected functionality recovered after resume. |
| Incident and Identity unavailable | SIGKILL of the disposable JVMs | Gateway returned 502 then circuit-open 503 for Incident. Monitoring continued. Restart restored Incident through a trial request. With Identity unavailable, protected access denied with 503. The existing JWKS 429 still carried Retry-After. |
| Incident PostgreSQL connectivity | Disabled login for the Incident application role and terminated its sessions | The listener stopped. The Kafka committed offsets did not advance, and the event left neither an inbox row nor an association. Monitoring remained available on its separate role. Gateway returned a sanitized dependency failure on an Incident read. |
| Pending inbox process crash | Reopened the role, restarted ingestion with processing disabled, then SIGKILL with the receipt pending | The restarted consumer committed the receipt. A second restart with the processor enabled completed it and produced one association. |
| Outbox completion failure | PostgreSQL rejected the PUBLISHED update for simulator recovery | Kafka delivered the resolution while the original record remained pending. Removing the fault allowed the same ID to complete. The inbox kept one row and one resolution evidence entry. |
| Alert projection failure | PostgreSQL rejected an opening outbox insert for a newly monitored simulator target | Observations remained durable. No partial alert or outbox row survived. Removing the fault let one alert open and publish. |
| Quarantine and requeue | PostgreSQL rejected one system alert-link timeline write | Failed effects rolled back. The opening became quarantined and its resolution stayed pending while an unrelated tenant progressed. Removing the fault and calling the guarded requeue preserved identity and produced two audit entries and one link event. |
| Concurrent processing and replay | Two Monitoring workers and two Incident workers, repeated exact receipts and new fixture episodes | Kafka offsets caught up. One row per event, one association per tenant/episode, separate incidents across tenants and one severity escalation were observed. |

### Measurements

| Signal | Observed sample |
| --- | --- |
| Workload | 6 concurrent clients × 8 authenticated reads across 2 workspaces |
| Completion | 48 completed, 48 successful, 0 failed |
| Request window and throughput | 776 ms and 61.86 requests/s |
| Response latency | 108 ms median, 132 ms p95, n=48 |
| Alert occurrence to processed incident | 21.432 s, n=1, including the broker outage and crash |
| Backlog recovery after broker resume | 15.756 s, n=1, through publication and inbox completion |
| Health lease recovery after crash | 45.300 s, n=1 |
| Final pending outbox and inbox | 0 and 0 |
| Duplicate business effects | 0 observed in the end-state uniqueness and timeline queries |

The broker fault produced a publication failure count of 1. The pending
outbox age sample was 2.356 s and the retry backlog sample reached 1.
The replacement reported one reclaimed lease. A throttled snapshot
can lag the exact database state. It showed zero expired outbox claims
after reclaim. Gateway reported an open circuit state while Incident
was down. The listener stop log included the validated event ID and
bounded DATABASE category. No credentials or event payloads were used
in the harness output.

## Confirmed defect

Incident consumer state and lag originally shared the PostgreSQL backlog
sampling cycle. During the isolated Incident database outage its listener
had stopped, but the last state gauge still reported 2 while the
sampler was waiting for a connection. The fix reads listener state and
the existing Kafka lag meters independently of that database cycle.
The regression test holds the database sampler blocked and checks that
both gauges still update. The backlog measurements remain sampled and
unavailable values remain distinct from zero.

Initial harness attempts also exposed an optional Hikari timeout override
that failed during packaged startup and a too-narrow outage assertion
that omitted Gateway 504. The harness now uses the default Incident
pool configuration and accepts the existing sanitized timeout response.
No production pool or timeout settings changed.

## Focused follow-up and remaining coverage

The rebuilt Incident service passed 53 tests with zero failures, errors or
skips. In the focused disposable PostgreSQL interruption, local JMX now
reported consumer state 1 while the listener was stopped and PostgreSQL
was still inaccessible. Kafka lag was NaN because the stopped consumer
had no live fetch meter. The previous run reported state 2 under the same
conditions. The timed full run and the focused follow-up used separate
disposable namespaces.

The scope did not include multi-node broker failover, cross-host
network faults, production resource saturation or sustained-load
capacity. Stale ownership rejection, exact HTTP no-replay assertions
and bulkhead cancellation retain their controlled-fixture evidence.
No other Maven modules or frontend suites were rerun. Node syntax,
the required disposable-run flag and git diff --check were verified.

The focused run also sampled quarantine backlog 1 and pending inbox
age 4.267 seconds before requeue. The initially empty snapshots were
from before the periodic refresh. The opening and its dependent
resolution processed after guarded recovery. All test JVMs stopped.
A read-only Docker label check found no remaining containers from any
attempt, and the generated signing keys were absent. Private logs were
retained for diagnosis. Persistent development resources were left alone.
