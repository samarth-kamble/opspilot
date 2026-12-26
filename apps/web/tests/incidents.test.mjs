import test from "node:test";
import assert from "node:assert/strict";
import { createElement as h } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { safeDestination } from "@/lib/auth/navigation";
import { associationSchema, createSchema, editSchema, eligible, emptyFilters, filterError, listState,
  noteSchema, resolutionSchema, transitions } from "@/features/incidents/contracts";
import { IncidentList } from "@/features/incidents/incident-list";
import { IncidentHeader, IncidentOverview } from "@/features/incidents/detail";
import { IncidentTimeline, IncidentAlerts } from "@/features/incidents/history";

const root = "/workspace/ops";
const id = "51a1047c-ce98-4ab3-aefb-60aa49a68877";
const detailsHref = root + "/incidents/" + id;
const openedAt = "2026-12-01T11:00:00Z";
const incident = { id, title: "Test issue", description: null, severity: "HIGH", status: "OPEN",
  assignedTo: null, openedAt, source: "MANUAL" };
const page = (items, index = 0) => ({ status: "ready", data: { page: index, size: 20, items, hasNext: true } });
const render = (component, props) => renderToStaticMarkup(h(component, props));
const header = (role, status) => render(IncidentHeader, {
  incident: { ...incident, status }, role, detailsHref, pathname: detailsHref + "/timeline",
});
const list = overrides => render(IncidentList, { root, role: "ENGINEER", state: page([]),
  filters: emptyFilters, change() {}, onPageChange() {}, ...overrides });

test("incident destinations permit only UUID detail and supported sections", () => {
  for (const path of [root + "/incidents", detailsHref, detailsHref + "/timeline", detailsHref + "/alerts"]) {
    assert.equal(safeDestination(path + "?discard=1"), path);
  }
  for (const path of [root + "/incidents/invalid", detailsHref + "/notes", detailsHref + "/alerts/extra"]) {
    assert.equal(safeDestination(path), "/login");
  }
  assert.match(header("VIEWER", "OPEN"), /aria-current="page"[^>]*>Timeline/);
});

test("only forward destinations are offered", () => {
  assert.deepEqual(transitions, { OPEN: ["INVESTIGATING", "MITIGATED", "RESOLVED"],
    INVESTIGATING: ["MITIGATED", "RESOLVED"], MITIGATED: ["RESOLVED"], RESOLVED: [] });
  assert.doesNotMatch(header("ENGINEER", "INVESTIGATING"), /Start investigation/);
  assert.doesNotMatch(header("ENGINEER", "MITIGATED"), /Mark mitigated/);
});

test("writers can open create, edit and lifecycle dialogs while viewers can only read", () => {
  for (const role of ["OWNER", "ADMIN", "ENGINEER"]) {
    assert.match(list({ role }), /Create incident/);
    assert.match(header(role, "OPEN"), /Edit incident.*Start investigation.*Mark mitigated.*Resolve incident/);
  }
  assert.doesNotMatch(list({ role: "VIEWER" }), /Create incident/);
  assert.doesNotMatch(header("VIEWER", "OPEN"), /Edit incident|Start investigation|Resolve incident/);
});

test("resolved incidents have no edit, assignment or association actions", () => {
  const status = "RESOLVED", role = "OWNER";
  assert.doesNotMatch(header(role, status), /Edit incident|Resolve incident|Reopen/);
  assert.doesNotMatch(render(IncidentOverview, { incident: { ...incident, status, assignedTo: id }, role }), /Reassign|Unassign/);
  assert.doesNotMatch(render(IncidentAlerts, { status, role, root, state: page([]) }), /Associate alert</);
});

test("eligible assignees require active writer membership", () => {
  for (const role of ["OWNER", "ADMIN", "ENGINEER", "VIEWER"]) {
    assert.equal(eligible({ role, active: true }), role !== "VIEWER");
    assert.equal(eligible({ role, active: false }), false);
  }
});

test("incident creation and editing enforce field limits and incident severity", () => {
  const input = { title: "x".repeat(200), description: "y".repeat(4000), severity: "LOW" };
  assert.ok(createSchema.safeParse(input).success);
  for (const patch of [{ title: " " }, { title: input.title + "x" }, { description: input.description + "y" }, { severity: "INFO" }]) {
    assert.ok(!createSchema.safeParse({ ...input, ...patch }).success);
  }
  assert.ok(!editSchema.safeParse({ ...input, rootCause: "x".repeat(4001) }).success);
});

test("resolution, note and association validation use backend constraints", () => {
  assert.ok(resolutionSchema.safeParse({ resolutionSummary: "Resolved" }).success);
  for (const resolutionSummary of ["  ", "x".repeat(4001)]) assert.ok(!resolutionSchema.safeParse({ resolutionSummary }).success);
  assert.ok(noteSchema.safeParse({ message: "x".repeat(2000) }).success);
  for (const message of [" ", "x".repeat(2001)]) assert.ok(!noteSchema.safeParse({ message }).success);
  assert.ok(associationSchema.safeParse({ alertId: id }).success);
  assert.ok(!associationSchema.safeParse({ alertId: "invalid" }).success);
});

test("all filters reset the page and enforce UTC ordering and pagination bounds", () => {
  const filters = { status: "OPEN", severity: "HIGH", source: "MANUAL", search: "text", assignedTo: id,
    openedFrom: "2026-01-01T00:00", openedTo: "2026-01-02T00:00" };
  const current = { filters: emptyFilters, page: 8 };
  for (const [key, value] of Object.entries(filters)) assert.equal(listState(current, { [key]: value }).page, 0);
  assert.equal(listState(current, -1).page, 0);
  assert.equal(listState(current, 1001).page, 1000);
  assert.equal(filterError(filters), undefined);
  assert.ok(filterError({ ...filters, openedTo: filters.openedFrom }));
  assert.ok(filterError({ ...filters, assignedTo: "bad" }));
  assert.deepEqual(listState({ filters, page: 3 }, emptyFilters), { filters: emptyFilters, page: 0 });
});

test("list separates unavailable, loading, error and empty results", () => {
  assert.match(list({}), /No incidents have been opened/);
  assert.match(list({ filters: { ...emptyFilters, search: "x" } }), /No incidents match/);
  assert.match(list({ state: { status: "unavailable" } }), /isn’t available/);
  assert.match(list({ state: { status: "loading" } }), /Loading incidents/);
  assert.match(list({ state: { status: "error" } }), /Couldn’t load incidents/);
  assert.match(list({ state: page([incident]) }), /Test issue/);
});

test("historical notes remain available only to writers and never submit disconnected", () => {
  const history = role => render(IncidentTimeline, { role, status: "RESOLVED", state: page([
    { id, actorType: "SYSTEM", eventType: "INCIDENT_CREATED", message: "Opened", occurredAt: openedAt },
    { id: "2", actorType: "USER", actorId: id, eventType: "NOTE_ADDED", message: "<script>", occurredAt: openedAt },
  ]) });
  for (const role of ["OWNER", "ADMIN", "ENGINEER"]) assert.match(history(role), /disabled[^>]*>Add note/);
  assert.doesNotMatch(history("VIEWER"), /Add note/);
  assert.match(history("VIEWER"), /System.*User · .*&lt;script&gt;/);
});

test("stored alert references link to workspace alert details without live condition data", () => {
  const html = render(IncidentAlerts, { root, role: "ENGINEER", status: "OPEN",
    state: page([{ id, alertId: id, serviceId: id, linkedAt: openedAt, linkedBy: null }]) });
  assert.ok(html.includes(root + "/alerts/" + id));
  assert.match(html, /Associate alert/);
  assert.doesNotMatch(html, /Firing|Unlink/);
});

test("alert resolution timeline renders the recorded reason without inferring recovery", () => {
  const message = "Administrative alert retirement (MONITORING_PAUSED) for alert " + id;
  const html = render(IncidentTimeline, { role: "VIEWER", status: "OPEN", state: page([{
    id, incidentId: id, eventType: "ALERT_RESOLUTION_RECORDED", actorType: "SYSTEM", actorId: null,
    message, occurredAt: incident.openedAt, createdAt: incident.openedAt,
  }]) });
  assert.match(html, /Alert resolution recorded/);
  assert(html.includes(message));
  assert.doesNotMatch(html, /Verified service recovery|Incident resolved/);
});
