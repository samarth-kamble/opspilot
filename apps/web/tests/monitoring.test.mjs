import test from "node:test";
import assert from "node:assert/strict";
import { createElement as element } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { HealthStatusBadge, OutcomeBadge } from "@/features/monitoring/components/health-status";
import { HealthHistory } from "@/features/monitoring/components/health-history";
import { ResponseTimeChart, ServiceOverview } from "@/features/monitoring/components/service-overview";
import { ServiceList } from "@/features/monitoring/components/services-list";
import { ServiceSettings } from "@/features/monitoring/components/service-settings";
import { healthDefaults, healthConfigurationSchema, serviceDetailsSchema } from "@/features/monitoring/schemas/service";
import { formatLatency, monitoringPermissions } from "@/features/monitoring/presentation";
import { workspaceNavigation } from "@/components/layouts/workspace/navigation";
import { safeDestination } from "@/lib/auth/navigation";

const service = {
  id: "6bc076ac-b320-47bb-9a8a-c0d896f3ce9c", name: "Test fixture", slug: "test-fixture",
  description: null, environment: "TEST", serviceType: "HTTP_API", baseUrl: null, active: true,
};
const basePath = "/workspace/platform/services";
const unavailable = { status: "unavailable" };
const page = (items) => ({ status: "ready", data: { items, page: 0, size: 20, hasNext: false } });
const markup = (Component, props) => renderToStaticMarkup(element(Component, props));
const check = { ...healthDefaults, endpointUrl: "https://service.example.test/health" };

test("health statuses and observation outcomes are readable without color", () => {
  for (const [status, label] of Object.entries({ UNKNOWN: "Unknown", HEALTHY: "Healthy", DEGRADED: "Degraded", DOWN: "Down", PAUSED: "Paused" })) {
    assert.match(markup(HealthStatusBadge, { status }), new RegExp(`>${label}<`));
  }
  for (const [outcome, label] of Object.entries({
    SUCCESS: "Success", TARGET_FAILURE: "Target failure", INTERNAL_FAILURE: "Check error", SECURITY_REJECTED: "Check blocked",
  })) {
    assert.match(markup(OutcomeBadge, { outcome }), new RegExp(`>${label}<`));
  }
});

test("service details follow the registration contract and accept omitted optional values as blank form inputs", () => {
  const input = { ...service, slug: "  Mixed-Case ", description: "", baseUrl: "" };
  assert.equal(serviceDetailsSchema.parse(input).slug, "mixed-case");
  for (const changes of [
    { name: " " }, { name: "x".repeat(151) }, { slug: "double--dash" }, { slug: "x".repeat(101) },
    { environment: "LIVE" }, { serviceType: "QUEUE" }, { description: "x".repeat(4001) },
    { baseUrl: "https://user@example.test/" }, { baseUrl: "http://127.0.0.1:8082" },
  ]) assert.equal(serviceDetailsSchema.safeParse({ ...input, ...changes }).success, false);
  assert.equal(serviceDetailsSchema.safeParse({ ...input, baseUrl: "https://example.test/" }).success, true);
});

test("health configuration checks URL syntax, method and backend bounds", () => {
  assert.equal(healthConfigurationSchema.safeParse(check).success, true);
  assert.equal(healthConfigurationSchema.safeParse({ ...check, method: "HEAD", intervalSeconds: 3600, timeoutMs: 30000,
    expectedStatusMin: 100, expectedStatusMax: 599, failureThreshold: 1, recoveryThreshold: 10 }).success, true);
  for (const changes of [
    { endpointUrl: "" }, { endpointUrl: "https://localhost" }, { endpointUrl: "https://host.example.test/#fragment" },
    { endpointUrl: "https://example.test:65536/" }, { endpointUrl: "https://example.test//health" }, { method: "POST" },
    { expectedStatusMin: 99 }, { expectedStatusMax: 600 }, { intervalSeconds: 9 }, { intervalSeconds: 3601 },
    { timeoutMs: 99 }, { timeoutMs: 30001 }, { failureThreshold: 11 }, { recoveryThreshold: 0 }, { recoveryThreshold: 1.5 },
  ]) assert.equal(healthConfigurationSchema.safeParse({ ...check, ...changes }).success, false);
});

test("timeout must be strictly shorter than interval and HTTP status bounds must be ordered", () => {
  assert.equal(healthConfigurationSchema.safeParse({ ...check, intervalSeconds: 10, timeoutMs: 9999 }).success, true);
  const invalid = healthConfigurationSchema.safeParse({ ...check, intervalSeconds: 10, timeoutMs: 10000,
    expectedStatusMin: 404, expectedStatusMax: 200 });
  assert.equal(invalid.success, false);
  assert.deepEqual(invalid.error.issues.map(({ path }) => path[0]).sort(), ["expectedStatusMax", "timeoutMs"]);
});

test("owner, admin, engineer and viewer see only the applicable monitoring actions", () => {
  for (const role of ["OWNER", "ADMIN", "ENGINEER", "VIEWER"]) {
    const permissions = monitoringPermissions(role);
    const list = markup(ServiceList, { basePath, state: page([service]), canManage: permissions.manage });
    const settings = markup(ServiceSettings, { role, service: { status: "ready", data: service }, configuration: unavailable });
    assert.equal(list.includes("Register service"), role !== "VIEWER");
    assert.equal(list.includes("Settings for Test fixture"), role !== "VIEWER");
    assert.equal(settings.includes("Pause monitoring"), role !== "VIEWER");
    assert.equal(settings.includes("Deactivate service"), role === "OWNER" || role === "ADMIN");
  }
});

test("empty lists, loading, unavailable and errors remain distinct", () => {
  assert.match(markup(ServiceList, { basePath, canManage: false, state: page([]) }), /No services registered/);
  assert.match(markup(ServiceList, { basePath, canManage: false, state: unavailable }), /services list isn’t available/);
  assert.match(markup(HealthHistory, { state: page([]) }), /No health observations yet/);
  assert.match(markup(HealthHistory, { state: { status: "loading" } }), /role="status".*Loading health history/s);
  assert.match(markup(HealthHistory, { state: { status: "error" } }), /role="alert".*Couldn’t load health history/s);
  assert.match(markup(ResponseTimeChart, { observations: [] }), /No response times to plot/);
});

test("history preserves diagnostic outcomes and missing values without inventing metrics", () => {
  const history = markup(HealthHistory, { state: page([{ id: service.id, checkedAt: "2026-01-15T07:00:00Z",
    outcomeKind: "SECURITY_REJECTED", statusCode: null, responseTimeMs: null, errorType: "SECURITY_BLOCKED" }]) });
  assert.match(history, /Check blocked/);
  assert.match(history, /Destination blocked/);
  assert.match(history, /Unavailable/);
  assert.doesNotMatch(history, /0 ms|Target failure/);
  assert.equal(formatLatency(0), "0 ms");
  assert.equal(formatLatency(null), "Unavailable");
  assert.match(markup(ServiceOverview, { service: unavailable, health: unavailable, observations: unavailable,
    configuration: { status: "ready", data: null } }), /No health check configured/);
});

test("disconnected settings disable save and preserve the consequence review for deactivation", () => {
  const settings = markup(ServiceSettings, { role: "OWNER", service: unavailable, configuration: unavailable });
  assert.match(settings, /<fieldset[^>]*disabled/);
  for (const label of ["Save changes", "Save health check", "Pause monitoring", "Resume monitoring"]) {
    assert.match(settings, new RegExp(`<button[^>]*disabled[^>]*>${label}<\\/button>`));
  }
  assert.match(settings, /Deactivation stops monitoring and preserves stored history/);
  assert.match(settings, /aria-haspopup="dialog"[^>]*>Deactivate service<\/button>/);
  assert.doesNotMatch(settings, /permanently delete/i);
});

test("Services is enabled and only implemented service paths survive sign-in", () => {
  const workspace = workspaceNavigation[0];
  assert.equal(workspace.items.find(({ label }) => label === "Services").route, "services");
  assert.equal(workspace.items.find((item) => item.label === "Alerts").route, "alerts");
  assert.equal(workspace.items.find((item) => item.label === "Incidents").route, "incidents");
  for (const path of [basePath, `${basePath}/${service.id}`, `${basePath}/${service.id}/history`, `${basePath}/${service.id}/settings`]) {
    assert.equal(safeDestination(path + "?page=1#content"), path);
  }
  for (const path of [`${basePath}/not-an-id`, `${basePath}/${service.id}/alerts`, `${basePath}/%2Fsettings`]) {
    assert.equal(safeDestination(path), "/login");
  }
});
