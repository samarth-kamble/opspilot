# ADR 0012 — Monitoring Service persistence foundation (OP-06.1)

- Date: 2026-12-14
- Status: Accepted

## Database ownership

Monitoring owns `opspilot_monitoring` on the existing PostgreSQL instance and listens
on port 8082. Use its own application role to own the logical database and run
Flyway migrations. The provisioning script retains existing data, refuses to
change an existing database owner, and rejects administrator roles and roles that
own other databases. Flyway clean is disabled. Hibernate validates the Flyway
schema, open-in-view is disabled, and JDBC uses UTC. Versioned DDL uses
`TIMESTAMPTZ` and the JPA entities use `Instant`.

Use Spring Boot's managed JPA and Flyway starters, Flyway's PostgreSQL module,
the PostgreSQL driver and the Testcontainers PostgreSQL module. There are no
version overrides or runtime dependencies on Identity.

## Schema and data access

| Table | Integrity and query paths |
| --- | --- |
| `services` | UUID primary key, validated environment and service type, case-insensitive slug uniqueness within each organization. The unique `(organization_id, id)` key also supports tenant listing and lookup. |
| `health_check_configs` | One configuration per service. The service reference includes the organization. GET and HEAD are the only methods. Expected statuses must form an inclusive range between 100 and 599. Intervals, timeouts and thresholds must be positive, and the timeout must be shorter than the interval. |
| `service_health_states` | One row per service. A composite service reference checks tenant ownership. A Hibernate `@Version` column rejects stale updates. Counters and response times are non-negative. |
| `health_check_results` | A composite foreign key to `(organization_id, service_id, id)` on configurations binds each observation to its tenant and service. The configuration's service reference enforces the service relationship transitively. Outcomes permit HTTP statuses from 100 through 599 and a bounded error summary. The history index orders by check time and UUID within each tenant and service. |

Use scalar UUID reference fields, as in Identity. Avoid ORM cascading deletes
and cross-database foreign keys. Organization and creator IDs come from
Identity. Future request authorization must verify the caller's tenant before
accessing a repository. Composite foreign keys validate stored relationships.

Tenant lookup methods scope queries to the organization. The internal due query
reads at most 100 enabled configurations with a non-null due time at or before the
cutoff, oldest first with UUID tie-breaking. A partial index supports that query.
The result history query returns at most 100 rows per organization and service,
newest first with UUID tie-breaking. Due reads do not claim work, coordinate
workers, or implement an execution policy.

The schema has no response body, headers, or credential fields. Future callers
must reject credential-bearing endpoint URLs and keep secrets out of diagnostic
logs and stored error summaries.

## Provision locally

Set `MONITORING_DB_USER` to a dedicated role name such as
`opspilot_monitoring_app`. Export `MONITORING_DB_PASSWORD` from your local secret
configuration. Set `MONITORING_DB_URL` only to override the default
`jdbc:postgresql://localhost:5432/opspilot_monitoring`.

```sh
docker compose up -d postgres
export MONITORING_DB_USER=opspilot_monitoring_app
# Export MONITORING_DB_PASSWORD from local secret configuration.
sh infrastructure/docker/postgres/provision-monitoring.sh
./mvnw -B -ntp -pl services/monitoring-service spring-boot:run
```

The script accepts `--container <postgres-container>` for an explicitly targeted
PostgreSQL container. Integration tests use this option with disposable
PostgreSQL to exercise the same provisioning SQL. Run
`./mvnw -B -ntp -pl services/monitoring-service -am clean verify` with Docker
available.

Local verification passed 11 tests against disposable PostgreSQL 17, including
the existing HTTP health probe test. The test suite validates the schema,
reprovisions the populated database and verifies the tenant, constraint and
query behavior. No persistent development database was provisioned.

## Prerequisites for outbound checks

Introduce a reviewed target policy before any worker can send requests. Enforce
an HTTP/HTTPS scheme allowlist, reject userinfo and raw credentials in URLs, and
check every resolved IPv4 and IPv6 address against private, loopback, link-local,
metadata and reserved address ranges. Bind validated DNS resolution to the actual
connection to prevent DNS rebinding. Disable redirect following by default, or
apply the same validation on every hop. Enforce the policy at the application
and egress-network layers and keep TLS certificate verification enabled.
Any future private-target support needs explicitly scoped egress and tenant
authorization.

Bound timeouts, response reads, concurrency and per-tenant work. Retain only
status, timing and a safe error classification. Tests must exercise blocked
destinations, redirect handling and DNS changes using controlled infrastructure.
