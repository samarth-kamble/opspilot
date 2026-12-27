# ADR 0037 — Redis cache-aside for Monitoring service details

## Boundary and security

Cache the stable service response for GET /api/v1/services/{id}. JWT and
live Identity session validation still precede controller execution on
both hits and misses. Use the verified organization ID with the service
ID in opspilot:monitoring:metadata:v1:{organizationId}:{serviceId}. The
stored typed JSON must match both identities. PostgreSQL remains the
authority for every write and for reads outside this specific boundary.
List queries, check configuration, live health, alert acknowledgements,
incident state, Identity decisions and credentials stay outside the cache.
A service base URL is eligible only when absent or an origin, so configured
URL paths and query strings are kept out of Redis.

Identity and Gateway use distinct security key namespaces and atomic
fixed-window scripts. INCR and PEXPIRE run together, do not extend a
blocked window and repair missing TTLs. Existing connect and operation
timeouts are one second. Redis failures fail closed in these components.
No confirmed rate-limit implementation defect required a change. Expiry
limits key lifetime, while distinct identifiers can still drive memory
growth within a window. Monitor Redis memory and avoid an eviction policy
that silently resets security counters. Consider deploying the optional
metadata cache on an independently managed Redis endpoint.

## Cache-aside and invalidation

On a miss, a single Lua operation reserves the key with an expiring
random token. Readers that find another reservation go directly to
PostgreSQL without waiting. The owner may replace its token with
validated JSON only if that token still exists. The value retains the
deadline established before reading PostgreSQL. Missing resources and
ineligible or oversized values release the reservation instead of
caching a response. Invalid values fall back to PostgreSQL and age out.

Updates and deactivation publish an invalidation event inside the
database transaction. Its after-commit handler deletes the key. This
also removes reservations, so a delayed reader cannot install a stale
snapshot after successful invalidation. Rollback leaves any previous
cache value intact. Registration creates a new UUID and has no previous
entry to invalidate. No Redis lock protects PostgreSQL correctness.

A read already in progress may still return an older snapshot to its
caller. A committed write can also race the short post-commit invalidation
window. If Redis is unavailable during invalidation, stale data on a
recovering cache can survive only through the original TTL. The default
maximum is 35 seconds including jitter. Enable the cache consistently
across Monitoring writers so they all issue invalidations. The cache
cannot provide strict read-after-write consistency during Redis faults.

## Configuration and telemetry

Caching is disabled by default. Defaults are 30 seconds TTL, up to five
seconds positive jitter, an 8 KiB JSON limit and 100 ms connect and
command timeouts. Configure these with MONITORING_METADATA_CACHE_* and
MONITORING_CACHE_REDIS_* settings. The optional Redis endpoint has no
Actuator health contribution. Cache errors fall back to PostgreSQL.
Counters and timers use fixed operation and outcome labels with no
organization or service identifiers.

## Observed workload

Two Spring application contexts in the Monitoring integration
test shared disposable PostgreSQL and Redis. The authenticated HTTP test
warmed JWT lookup, connections and the database pool, then made 48 GETs
per mode with four concurrent clients. The enabled run began with an
empty metadata entry. PostgreSQL retrieval counts come from the meter
at the authoritative read boundary. Percentiles use nearest ranks.

| Mode | Requests | PostgreSQL retrievals | Cache hits | p50 | p95 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Disabled | 48 | 48 | 0 | 7.82 ms | 9.82 ms |
| Enabled | 48 | 4 | 44 | 8.02 ms | 16.06 ms |

The enabled hit ratio was 91.7%. Four initial concurrent readers went to
PostgreSQL because readers do not wait on the fill token. The sample
demonstrates fewer database retrievals with higher measured latency in
this local run. Live authorization was included in both modes. The
sample does not establish production capacity. Disposable integration
tests also verified failed authorization on hits, stale fill rejection
across application instances, rollback, expiry, deactivation and fallback
during Redis downtime. Prior distributed verification covers the separate
Gateway and Identity Redis fail-closed paths.
