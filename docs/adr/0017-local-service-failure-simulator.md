# ADR 0017 — Local service failure simulator

Use Java 27 and Spring Boot MVC, inherited from the OpsPilot Maven parent.
The simulator lives under `tools/service-simulator` and builds explicitly
with the root wrapper and its own POM. The seven production applications
remain the only reactor modules. Monitoring reaches the simulator by HTTP.

Each simulated service has independent synchronized configuration, request
counts and a cursor for its deterministic intermittent sequence. Updates
copy sequence data, and probes take a snapshot before any artificial delay.
Scenario changes and reset affect future probes.

The server is forced to bind to IPv4 loopback. The control API checks the
local peer and Host, rejects browser-origin requests, and limits fixed-length
JSON bodies to 4096 bytes. It exposes no configurable outbound operation.
Tomcat bounds threads, connections and its accept queue. Delayed replies
use four dedicated workers with no task queue. Async servlet processing
keeps control requests available during delays. Saturation returns 503.
Shutdown interrupts outstanding waits and closes the loopback listener.

The end-to-end test launches the standalone JAR, uses disposable PostgreSQL,
and registers applications through the existing Monitoring API with a test
Identity fixture. It exercises production scheduler, executor, destination
validation, state transitions and persistence code. A controlled DNS fixture
supplies loopback responses without editing the hosts file. The default
outbound policy rejects the same destination. The manual workflow uses the
existing exact-host-and-port development allowlist and keeps Gateway unchanged.

Build, run and verify using the commands in
[the simulator README](../../tools/service-simulator/README.md).
