import { test } from "node:test";
import assert from "node:assert/strict";
import { createElement as h } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { QueryClient } from "@tanstack/react-query";
import { alertParams } from "@/features/alerts/api";
import { alertKeys, alertPolling } from "@/features/alerts/hooks";
import { incidentParams } from "@/features/incidents/api";
import { incidentKeys } from "@/features/incidents/hooks";
import { monitoringKeys } from "@/features/monitoring/hooks/use-monitoring";
import { activeIncidents, attention, feed, healthIssues, overviewFilters as filters } from "@/features/overview/data";
import { Overview } from "@/features/overview/workspace-overview";
import { ApiError, SessionScopeError } from "@/lib/api/errors";

const ready = (...data) => ({ status: "ready", data });
const root = "/workspace/ops";
const incident = { id: crypto.randomUUID(), title: "Failed rollout", status: "OPEN", severity: "HIGH",
  openedAt: "2026-12-21T10:00:00Z", version: 0 };
const service = { id: crypto.randomUUID(), name: "Worker", serviceType: "WORKER", environment: "PRODUCTION" };
const alert = { id: crypto.randomUUID(), serviceName: service.name, title: "Queue delay", lastSeenAt: incident.openedAt,
  severity: "MEDIUM" };
const render = props => renderToStaticMarkup(h(Overview, { root, role: "VIEWER", actions: "Write controls",
  active: ready(incident), recent: ready(incident), services: ready(service), alerts: ready(alert),
  issues: healthIssues(ready(service), ready()), ...props }));
const scope = { workspaceId: crypto.randomUUID(), auth: "session" };

test("overview uses bounded first pages with explicit attention and active status filters", () => {
  assert.deepEqual(alertParams(attention, 0), { page: 0, size: 20, status: "FIRING", acknowledged: false });
  const incidents = [filters.open, filters.investigating, filters.mitigated, filters.recent].map(f => incidentParams(f, 0));
  assert.deepEqual(incidents.map(x => x.status), ["OPEN", "INVESTIGATING", "MITIGATED", undefined]);
  const services = [filters.services, filters.down, filters.degraded];
  assert.deepEqual(services.map(x => x.status), [undefined, "DOWN", "DEGRADED"]);
  assert.ok([...services, ...incidents].every(x => x.page === 0 && x.size === 20));
});

test("active results preserve opening order and prefer the later version across a transition", () => {
  const next = { ...incident, status: "INVESTIGATING", version: 1 };
  const older = { ...incident, id: crypto.randomUUID(), openedAt: "2026-12-20T09:00:00Z" };
  assert.deepEqual(activeIncidents([ready(incident, older), ready(next), ready()]).data, [next, older]);
  assert.equal(healthIssues(ready(service), ready(service)).data.length, 1);
});

test("overview limits visible records and links to existing workspace routes", () => {
  const services = ready(...Array.from({ length: 7 }, (_, n) => ({ ...service, id: String(n), name: "Service " + n })));
  const html = render({ services });
  for (const [path, row] of [["services", service], ["alerts", alert], ["incidents", incident]]) {
    assert.ok(html.includes('href="' + root + "/" + path + '"'));
    assert.ok(html.includes('href="' + root + "/" + path + "/" + row.id + '"'));
  }
  assert.match(html, /Service 4/);
  assert.doesNotMatch(html, /Service 5|Service 6/);
  assert.match(html, /Down/);
  assert.match(html, /High/);
});

test("independent loading, error and unavailable sections never imply zero or aggregate performance", () => {
  const html = render({ recent: { status: "loading" }, alerts: { status: "error" }, issues: { status: "unavailable" } });
  assert.match(html, /Failed rollout/);
  assert.match(html, /Worker/);
  assert.match(html, /Loading incidents/);
  assert.match(html, /Couldn’t load alerts/);
  assert.match(html, /Service health issues temporarily unavailable/);
  assert.doesNotMatch(html, /No down|No firing|>0<|MTTR|MTTD|uptime|SLA|\d+%/i);
  const empty = render({ alerts: ready(), issues: ready(), active: ready() });
  assert.match(empty, /No down or degraded/);
  assert.match(empty, /No active incidents/);
  assert.match(empty, /No firing alerts/);
});

test("a partial status query failure cannot be mistaken for an empty queue", () => {
  const error = { status: "error" };
  assert.equal(activeIncidents([ready(), error, ready()]).status, "error");
  assert.equal(healthIssues(ready(), { status: "unavailable" }).status, "unavailable");
  const html = render({ active: activeIncidents([ready(incident), error, ready()]), recent: ready() });
  assert.match(html, /Some results are unavailable/);
  assert.match(html, /Failed rollout/);
});

test("background failures keep confirmed data with warning but never retain revoked or obsolete data", () => {
  const failed = error => feed({ data: { items: [alert] }, isError: true, isRefetchError: true, error }, "alerts");
  const html = render({ alerts: failed(new ApiError("offline", 503)) });
  assert.match(html, /Refresh failed/);
  assert.match(html, /Queue delay/);
  for (const error of [new SessionScopeError(), new ApiError("denied", 403), new ApiError("expired", 401)]) {
    assert.doesNotMatch(render({ alerts: failed(error) }), /Queue delay/);
  }
  assert.equal(feed({ isError: true, error: new ApiError("offline", 503) }, "alerts").status, "unavailable");
});

test("only operational writers receive quick actions", () => {
  for (const role of ["OWNER", "ADMIN", "ENGINEER"]) assert.match(render({ role }), /Write controls/);
  assert.doesNotMatch(render({ role: "VIEWER" }), /Write controls/);
});

test("shared list keys isolate tenant and session changes and foreground polling backs off", () => {
  const keys = context => [
    monitoringKeys(context).list(filters.services),
    alertKeys(context).list(attention, 0),
    incidentKeys(context).list(filters.recent, 0),
  ];
  const client = new QueryClient();
  for (const key of keys(scope)) client.setQueryData(key, { items: [] });
  for (const other of [{ ...scope, workspaceId: crypto.randomUUID() }, { ...scope, auth: "different" }]) {
    for (const key of keys(other)) assert.equal(client.getQueryData(key), undefined);
  }
  const policy = alertPolling(scope);
  assert.equal(policy.refetchIntervalInBackground, false);
  const delay = error => policy.refetchInterval({ state: { error } });
  assert.equal(delay(null), 15000);
  assert.equal(delay(new ApiError("throttled", 429, undefined, 60)), 60000);
  assert.equal(delay(new ApiError("denied", 403)), false);
  client.clear();
});
