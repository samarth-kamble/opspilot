# 0021. Tenant-scoped alert reads and independent acknowledgement

Monitoring serves these contracts directly at http://localhost:8082. Gateway routing is scheduled for OP-07.5. All five contracts require an RS256 bearer with a live session and active organization. Existing security filters revalidate Identity and fail closed. All roles may read. OWNER, ADMIN and ENGINEER may acknowledge or clear acknowledgement. The actor and tenant come from the validated principal.

| Method and path | Successful response |
| --- | --- |
| GET /api/v1/alerts | A slice of alert summaries |
| GET /api/v1/alerts/{alertId} | Summary fields plus opening provenance |
| GET /api/v1/alerts/{alertId}/occurrences | A slice of evidence records |
| POST /api/v1/alerts/{alertId}/acknowledge | Confirmed detail with acknowledgement |
| POST /api/v1/alerts/{alertId}/unacknowledge | Confirmed detail after clearing acknowledgement |

Success returns 200. Both actions use an empty request body. Detail includes the opening event type and observed time when available. Legacy opening provenance is null. Evidence contains its identifier, event type, observed time, optional HTTP status and optional sanitized error category. SERVICE_DOWN and SERVICE_RECOVERED identify probe transitions. MONITORING_PAUSED, MONITORING_RESUMED, MONITORING_RECONFIGURED and SERVICE_DEACTIVATED identify administrative actions when evidence exists. RECONCILED_DOWN and STATE_RECONCILED identify reconciliation. Acknowledgement does not create probe evidence. Occurrence count counts distinct abnormal-condition evidence. Recovery or retirement evidence may also appear on the occurrence pages.

List filters combine status, severity, serviceId, source, acknowledged and ISO instant bounds from (inclusive) and to (exclusive) on firstSeenAt. Dates use the supported years 1970–9999. Both collection endpoints return items, page, size and hasNext. Page is zero-based, bounded at 1000, and size defaults to 20 with range 1–100. List sort accepts firstSeenAt,desc (default) or firstSeenAt,asc. Occurrences accept observedAt,desc (default) or observedAt,asc. UUID breaks timestamp ties in the same direction. Offset pages are independent reads; concurrent writes may move entries between pages. Queries use tenant predicates and fetch at most one extra row. Service names come from a join that includes inactive services.

V6 adds a nullable acknowledgement timestamp and actor UUID with an all-or-none check. A first successful acknowledgement records the database clock and actor. Repeats preserve the original actor and timestamps. Any authorized writer may clear both values. Actual changes advance the optimistic version and update time. The actor is a historical Identity UUID without a cross-database foreign key.

Each mutation locks the tenant-owned service first and rereads the alert in the same transaction. This serializes with OP-07.2 resolution and administrative retirement. Acknowledgement that commits first remains visible on the resolved episode. Resolution that commits first causes a 409 on either action. Later episodes begin unacknowledged. Reads and writes use the committed projection and never run pending events inline. Missing and foreign alerts share the same 404, including evidence requests. Invalid input returns 400, insufficient role 403, missing/invalid authentication 401 and unavailable session validation 503.

## Local simulator verification

Use the dedicated disposable workspace and simulator setup in tools/service-simulator/README.md. Start Monitoring using the local-dev command in ADR 0020 with the health scheduler and alert processor enabled. Register payment and configure its simulator health endpoint with the documented 10-second interval and failure/recovery thresholds of two. With a verified workspace bearer exported as MONITORING_ACCESS_TOKEN:

```sh
curl -fsS -X PUT http://127.0.0.1:8090/control/services/payment/scenario \
  -H 'Content-Type: application/json' -d '{"scenario":"UNAVAILABLE"}'
curl -fsS 'http://localhost:8082/api/v1/alerts?status=FIRING' \
  -H "Authorization: Bearer $MONITORING_ACCESS_TOKEN"
```

After two failed probes and a processor poll, select the returned payment alert ID. Use the collection to acknowledge it and inspect occurrences. Set the simulator scenario to HEALTHY. After two successful probes and projection, detail shows RESOLVED, SERVICE_RECOVERED and the retained acknowledgement. Either acknowledgement action now returns 409. The packaged-simulator integration test exercises this path using disposable PostgreSQL and an isolated Identity fixture.
