# OP-12.3 distributed reliability verification

Run from a host with Docker Desktop, Node 24, JDK 27 and packaged Gateway,
Identity, Monitoring, Incident and Java service simulator JARs at their
normal Maven target paths. The harness uses those JARs as-is. Compatible
local images must already exist for pgvector/pgvector:pg17, redis:8-alpine
and apache/kafka:4.1.1. It never pulls images or runs Compose.

```sh
node tools/reliability/verify.mjs --disposable
```

The explicit flag is required. The harness accepts no external URLs,
credentials, container names, database addresses or topic overrides.
It allocates loopback ports and creates fresh labeled containers without
persistent mounts. Before each fault it verifies the container belongs
to this run. It also verifies ownership of a JVM before terminating it.
Temporary credentials live in process memory and generated signing keys
live under the private run directory.

The default workload uses two workspaces, three monitored services (two used by the load probe), six
concurrent clients and eight requests per client. Set
OPSPILOT_LOAD_WORKERS to 1–10 or OPSPILOT_LOAD_ROUNDS to 1–25 for a different
bounded workload. Recovery uses polling with deadlines. The watchdog
requests shutdown after nine minutes. Individual subprocess calls are
bounded to 25 seconds. The default measurement is a short local burst.

The harness pauses only its own Kafka and Redis containers, bars only its
disposable Incident database role from login, uses scoped database
constraints to simulate specific write failures, and sends SIGKILL only
to its own JVMs. It reuses documented lease recovery and guarded requeue.
Temporary JMX metrics exposure on loopback verification JVMs supports
local attachment. Production Actuator HTTP exposure is unchanged.

The harness stops its processes and containers and removes signing keys on
success, failure, SIGINT or SIGTERM. Private logs remain for investigation.
If the harness itself is killed without cleanup, identify orphaned Docker
resources by the exact run label shown on the first RUN line. Inspect
each match and confirm ownership before stopping it. Never prune Docker
globally. Remove the two generated PEM files from that run directory
after stopping its JVMs.

After rebuilding Incident, the targeted database fault and quarantine
recheck can be run independently.

```sh
node tools/reliability/verify.mjs --disposable --postgres-only
```

For the final Phase 3 smoke test, build the application and simulator
JARs first, then run the focused mode. It enables the Redis metadata
cache and exercises service registration, simulator outage and recovery,
Kafka and inbox processing, manual resolution and access denial on the
disposable stack.

```sh
node tools/reliability/verify.mjs --disposable --phase3-smoke
```
