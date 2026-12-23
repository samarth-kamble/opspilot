import test from "node:test";
import assert from "node:assert/strict";
import { createElement as h } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { Dialog } from "@/components/ui/dialog";
import { safeDestination } from "@/lib/auth/navigation";
import { AlertsList } from "@/features/alerts/alerts-list";
import { AlertDetails } from "@/features/alerts/alert-detail";
import { Severity, Condition, Acknowledgement } from "@/features/alerts/indicators";
import { evidenceLabels } from "@/features/alerts/contracts";
import { IntegrationsList } from "@/features/integrations/integrations-list";
import { IntegrationForm } from "@/features/integrations/create-integration";
import { integrationSchema } from "@/features/integrations/contracts";
import { TokenDisclosure } from "@/features/integrations/token-disclosure";

const root = "/workspace/ops";
const serviceId = "6bc076ac-b320-47bb-9a8a-c0d896f3ce9c";
const at = "2026-12-01T11:00:00Z";
const alert = {
  id: "51a1047c-ce98-4ab3-aefb-60aa49a68877", serviceId, serviceName: "Test service",
  title: "Failure <script>", description: null, severity: "HIGH", status: "FIRING",
  source: "HEALTH_CHECK", alertType: "SERVICE_UNAVAILABLE", occurrenceCount: 2,
  acknowledged: false, acknowledgedAt: null, acknowledgedBy: null,
  firstSeenAt: at, lastSeenAt: at, createdAt: at, updatedAt: at, resolvedAt: null, resolutionReason: null,
  opening: { observedAt: at, eventType: "SERVICE_DOWN" },
};
const integration = { id: alert.id, serviceId, name: "Test integration", enabled: true,
  type: "GENERIC_WEBHOOK", createdAt: at, rotatedAt: null, updatedAt: at };
const ready = data => ({ status: "ready", data });
const page = items => ready({ items, page: 0, size: 20, hasNext: false });
const render = (Component, props) => renderToStaticMarkup(h(Component, props));
const list = props => render(AlertsList, { root, role: "ENGINEER", state: page([alert]), onChange() {}, ...props });
const detail = props => render(AlertDetails, { root, role: "ENGINEER", alertId: alert.id,
  state: ready(alert), evidence: page([]), ...props });

test("only implemented alert and integration routes survive sign-in", () => {
  for (const path of [root + "/alerts", root + "/alerts/" + alert.id, root + "/settings/integrations"]) {
    assert.equal(safeDestination(path + "?token=discard#discard"), path);
  }
  for (const path of ["/incidents/bad", "/alerts/bad", "/alerts/" + alert.id + "/notes"]) {
    assert.equal(safeDestination(root + path), "/login");
  }
});

test("severity, condition and acknowledgement remain independently readable", () => {
  for (const label of ["Critical", "High", "Medium", "Low", "Info"]) {
    assert.match(render(Severity, { value: label.toUpperCase() }), new RegExp(">" + label + "<"));
  }
  for (const label of ["Firing", "Resolved"]) {
    assert.match(render(Condition, { value: label.toUpperCase() }), new RegExp(label));
  }
  assert.match(render(Acknowledgement, { alert }), /Unacknowledged/);
  assert.match(render(Acknowledgement, { alert: { ...alert, acknowledged: true } }), /Acknowledged/);
  assert.match(list(), /Failure &lt;script&gt;/);
});

test("filters match Monitoring and distinguish filtered, empty, unavailable, loading and failure states", () => {
  const html = list({ state: page([]) });
  for (const key of ["serviceId", "severity", "source", "status", "acknowledged", "from", "to"]) {
    assert.match(html, new RegExp('name="' + key + '"'));
  }
  assert.doesNotMatch(html, /type="search"/);
  assert.match(html, /No alerts have been recorded/);
  assert.match(list({ state: page([]), filters: { status: "FIRING" } }), /No alerts match/);
  assert.match(list({ state: { status: "unavailable" } }), /alerts list isn’t available/);
  assert.match(list({ state: { status: "loading" } }), /Loading alerts/);
  assert.match(list({ state: { status: "error" } }), /Couldn’t load alerts/);
  assert.match(detail({ state: { status: "unavailable" } }), /Alert details aren’t available/);
});

test("only writers see disabled acknowledgement controls on firing alerts", () => {
  for (const role of ["OWNER", "ADMIN", "ENGINEER"]) {
    for (const view of [list, detail]) {
      assert.match(view({ role }), /<button[^>]*disabled[^>]*>Acknowledge<\/button>/);
    }
  }
  assert.match(detail({ state: ready({ ...alert, acknowledged: true }) }), />Unacknowledge<\/button>/);
  for (const view of [list, detail]) assert.doesNotMatch(view({ role: "VIEWER" }), />Acknowledge<\/button>/);
});

test("resolved alerts preserve metadata and omit mutation controls", () => {
  const resolved = { ...alert, acknowledged: true, acknowledgedAt: at, acknowledgedBy: "original-actor",
    status: "RESOLVED", resolutionReason: "INTEGRATION_DISABLED", resolvedAt: at };
  const html = detail({ state: ready(resolved) });
  assert.match(html, /original-actor/);
  assert.match(html, /Administrative retirement · Integration disabled/);
  assert.doesNotMatch(html + list({ state: page([resolved]) }), />Unacknowledge<\/button>/);
});

test("evidence separates health recovery, retirement, reconciliation and producer reports", () => {
  assert.match(evidenceLabels.SERVICE_RECOVERED, /Verified recovery/);
  assert.match(evidenceLabels.EXTERNAL_RESOLVED, /Producer reported/);
  assert.match(evidenceLabels.RECONCILED_DOWN, /Reconciliation/);
  assert.match(evidenceLabels.STATE_RECONCILED, /Reconciliation/);
  for (const type of ["MONITORING_PAUSED", "MONITORING_RECONFIGURED", "SERVICE_DEACTIVATED", "INTEGRATION_DISABLED", "EXTERNAL_RETIRED"]) {
    assert.match(evidenceLabels[type], /Administrative retirement/);
    assert.doesNotMatch(evidenceLabels[type], /recovery/i);
  }
  const html = detail({ evidence: page([{ id: "event", observedAt: at, eventType: "EXTERNAL_FIRING",
    httpStatusCode: null, errorType: null }]) });
  assert.match(html, /Webhook delivery · Firing/);
  assert.match(html, /2 abnormal condition occurrences/);
  assert.match(html, /Unavailable<\/td><td[^>]*>Unavailable/);
});

test("integration creation requires a bounded name, service UUID and supported type", () => {
  const valid = { name: "a".repeat(150), serviceId, type: "GENERIC_WEBHOOK" };
  assert.equal(integrationSchema.safeParse(valid).success, true);
  for (const invalid of [{ name: " " }, { name: "a".repeat(151) }, { serviceId: "" }, { type: "OTHER" }]) {
    assert.equal(integrationSchema.safeParse({ ...valid, ...invalid }).success, false);
  }
  const form = renderToStaticMarkup(h(Dialog, {}, h(IntegrationForm, { services: [{ id: serviceId, name: "Test service" }] })));
  assert.match(form, /Test service/);
  assert.match(form, /<button[^>]*disabled[^>]*>Create integration/);
});

test("all roles see safe integration metadata, only administrators see management interfaces", () => {
  for (const role of ["OWNER", "ADMIN", "ENGINEER", "VIEWER"]) {
    const html = render(IntegrationsList, { role, root, state: page([integration]) });
    assert.match(html, /Test integration/);
    for (const action of ["New integration", "Rotate token", "Disable"]) {
      assert.equal(html.includes(action), role === "OWNER" || role === "ADMIN");
    }
  }
  assert.doesNotMatch(render(IntegrationsList, { role: "ADMIN", root, state: page([{ ...integration, enabled: false }]) }), /Rotate token/);
  assert.match(render(IntegrationsList, { role: "VIEWER", root, state: page([]) }), /No alert integrations/);
  assert.match(render(IntegrationsList, { role: "VIEWER", root, state: { status: "unavailable" } }), /integrations list isn’t available/);
});

test("one-time disclosure omits credentials from initial markup and never claims a copy on render", () => {
  const token = "test-only-sensitive-value";
  const html = render(TokenDisclosure, { token });
  assert.equal(html.includes(token), false);
  assert.match(html, /Reveal token/);
  assert.match(html, /Copy token/);
  assert.doesNotMatch(html, /Token copied/);
  assert.equal(render(TokenDisclosure, { token: "" }), "");
});
