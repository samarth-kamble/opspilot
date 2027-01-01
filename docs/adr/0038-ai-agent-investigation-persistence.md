# ADR 0038: Persist AI Agent investigations in a dedicated database

- Date: 2027-01-01
- Status: Accepted

## Decision

AI Agent Service owns `opspilot_ai_agent` on the existing PostgreSQL
instance. A dedicated role applies Flyway V1, and Hibernate validates the
schema with UTC handling and no open session in the web view. Organization,
incident and requesting-user UUIDs are external references. Only local tables
participate in database relationships. Future requests must resolve caller
authorization and incident ownership through authorized service APIs before
creating investigations.

An investigation begins `PENDING`. It can transition to `RUNNING` or
`CANCELLED`. Running attempts can transition to `COMPLETED`, `FAILED` or
`CANCELLED`. Terminal attempts cannot transition again. Each transition assigns
its timestamp, and the database validates timestamp order and status
consistency. Cancellation before execution records a completion time without
a start time. The lifecycle trigger applies the same transition rules to SQL
writes. JPA uses a version column to reject stale writes. A partial unique
index allows one active attempt per organization and incident and preserves
historical attempts.

Each attempt can have one result with bounded hypothesis, summary and model
identifier fields. Recovery recommendations and limitations (including
missing evidence) are bounded JSON string arrays. Confidence is categorical
(`LOW`, `MEDIUM`, `HIGH`). Evidence rows carry a source type, reference,
bounded text snapshot and capture time. Both child tables use composite
tenant-consistent foreign keys. Tenant predicates are mandatory in all
repository reads. Ordered history, status and evidence queries return at most
100 rows, with UUID tie-breakers. Keyset pagination can be added when a caller
needs to traverse larger histories.

## Boundaries

This checkpoint establishes storage and the lifecycle state machine. Before
execution is introduced, the worker and application layer must define claim
and retry semantics, authorization, and a transaction that writes the result
and completes the attempt together. Evidence collection, AI inference, vector
indexing, RAG, MCP, recovery and public investigation endpoints are deferred.
Both configured Ollama model identifiers remain unchanged. Startup and health
do not contact Ollama.

See [AI Agent database provisioning](../operations/ai-agent-database.md).
