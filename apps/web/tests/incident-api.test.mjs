import { publicApi } from "@/lib/api/http";
import { login } from "@/features/auth/api/auth-api";
import { after, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { createFormControl } from "react-hook-form";
import { AxiosError } from "axios";
import { QueryClient } from "@tanstack/react-query";
import { api, captureApiScope } from "@/lib/api/client";
import { bindAuthCache } from "@/lib/auth/query-cache";
import { getSessionManager } from "@/lib/auth/session";
import { useAuthStore } from "@/stores/auth-store";
import { SessionScopeError } from "@/lib/api/errors";
import { alertPolling } from "@/features/alerts/hooks";
import { emptyFilters, metadataPatch } from "@/features/incidents/contracts";
import { incidentParams, getIncident, listIncidents, writeIncident, timeline, associations } from "@/features/incidents/api";
import { incidentKeys, incidentOptions } from "@/features/incidents/hooks";

const uuid = () => crypto.randomUUID();
const id = uuid(), tenant = uuid(), actor = uuid(), at = "2026-12-20T08:00:00.123456Z";
const values = { title: "Test issue", severity: "HIGH" };
const incident = { ...values, id, organizationId: tenant, status: "OPEN", source: "MANUAL", assignedTo: null,
  description: null, rootCause: null, resolutionSummary: null, createdBy: actor, openedAt: at, createdAt: at, updatedAt: at,
  investigatingAt: null, mitigatedAt: null, resolvedAt: null, version: 0 };
const target = { id, status: "OPEN" };
const page = (...items) => ({ items, page: 0, size: 20, hasNext: false });
const client = new QueryClient();
const unbind = bindAuthCache(useAuthStore, client);
const storage = new Map(), events = new EventTarget();
globalThis.window = { localStorage: { getItem: key => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value) },
  addEventListener: events.addEventListener.bind(events), removeEventListener: events.removeEventListener.bind(events) };
Object.defineProperty(globalThis, "navigator", { configurable: true, value: { locks: { request: (_name, _options, run) => run() } } });

let scope, calls = [], reply, keys;
api.defaults.adapter = publicApi.defaults.adapter = async config => {
  calls.push(config);
  const response = { config, status: 200, headers: {}, ...reply(config) };
  if (response.status >= 400) throw new AxiosError("failed", "ERR_BAD_RESPONSE", config, {}, response);
  return response;
};
const mutate = operation => incidentOptions(scope, client).mutationFn(operation);
const body = () => JSON.parse(calls.at(-1).data);
const stale = key => client.getQueryState(key)?.isInvalidated;
beforeEach(async () => {
  client.clear();
  const user = { id: actor, name: "Engineer", email: "engineer@example.test", emailVerified: true };
  const claims = { sub: actor, sid: uuid(), role: "ENGINEER", org_id: tenant, exp: Math.floor(Date.now() / 1000) + 900 };
  const accessToken = "e30." + Buffer.from(JSON.stringify(claims)).toString("base64url") + ".fixture";
  reply = () => ({ data: { user, accessToken, tokenType: "Bearer", expiresIn: 900 } });
  await login({ email: user.email, password: "disposable fixture password" });
  scope = { auth: captureApiScope(), workspaceId: tenant };
  keys = incidentKeys(scope);
  calls = [];
  reply = () => ({ data: incident });
});
after(() => { client.clear(); unbind(); getSessionManager().dispose(); });

test("incident filters omit blanks, preserve UTC bounds and use bounded pages", async () => {
  assert.deepEqual(incidentParams(emptyFilters, 0), { page: 0, size: 20 });
  const filters = { status: "OPEN", severity: "HIGH", source: "MANUAL", assignedTo: actor,
    search: "queue", openedFrom: "2026-01-01T00:00", openedTo: "2026-02-01T00:00" };
  reply = () => ({ data: page(incident) });
  await listIncidents(scope, filters, 1000);
  assert.deepEqual(calls[0].params, { ...filters, page: 1000, size: 20,
    openedFrom: "2026-01-01T00:00:00.000Z", openedTo: "2026-02-01T00:00:00.000Z" });
  for (const n of [-1, 1.5, 1001]) assert.throws(() => incidentParams(filters, n));
  assert.throws(() => incidentParams({ ...filters, openedFrom: "2025-02-30T00:00" }, 0));
});

test("detail keys isolate workspaces and tenant mismatches fail closed", async () => {
  const other = { ...scope, workspaceId: uuid() };
  assert.notDeepEqual(keys.detail(id), incidentKeys(other).detail(id));
  await assert.rejects(getIncident(other, id), SessionScopeError);
  assert.equal(calls.length, 0);
  const signal = new AbortController().signal;
  assert.deepEqual(await getIncident(scope, id, signal), incident);
  assert.equal(calls[0].signal, signal);
  reply = () => ({ data: { ...incident, organizationId: other.workspaceId } });
  await assert.rejects(getIncident(scope, id), SessionScopeError);
});

test("creation uses confirmed IDs, strips managed fields and invalidates lists", async () => {
  const list = keys.list(emptyFilters, 0);
  client.setQueryData(list, page());
  reply = () => ({ data: incident, status: 201 });
  assert.equal((await mutate({ kind: "create", values: { ...values, id, status: "OPEN" } })).incident.id, id);
  assert.deepEqual(body(), values);
  assert.equal(client.getQueryData(keys.detail(id)).id, id);
  assert.ok(stale(list));
});

test("ambiguous creation refreshes lists without automatic replay", async () => {
  const list = keys.list(emptyFilters, 0);
  client.setQueryData(list, page());
  reply = () => ({ status: 504 });
  const options = incidentOptions(scope, client);
  assert.equal(options.retry, false);
  await assert.rejects(client.getMutationCache().build(client, options).execute({ kind: "create", values }), /may have completed/);
  assert.equal(calls.length, 1);
  assert.ok(stale(list));
});

test("a draft survives a cache refresh and only dirty metadata is sent, including explicit clears", async () => {
  const key = keys.detail(id);
  client.setQueryData(key, { ...incident, description: "Description", rootCause: "Cause" });
  const form = createFormControl({ defaultValues: client.getQueryData(key) });
  const unsubscribe = form.subscribe({ formState: { dirtyFields: true }, callback() {} });
  form.setValue("title", "Unsaved", { shouldDirty: true });
  form.setValue("description", "", { shouldDirty: true });
  form.setValue("rootCause", "", { shouldDirty: true });
  client.setQueryData(keys.detail(id), { ...incident, title: "Refetched", severity: "LOW" });
  const dirty = Object.fromEntries(["title", "description", "rootCause", "severity"].map(name => [name, form.getFieldState(name).isDirty]));
  const patch = metadataPatch(form.getValues(), dirty);
  unsubscribe();
  await mutate({ kind: "edit", target, values: patch });
  assert.equal(calls[0].method, "patch");
  assert.deepEqual(body(), { title: "Unsaved", description: null, rootCause: null });
});

test("assignment uses a user UUID and unassignment sends explicit null", async () => {
  for (const assignedTo of [actor, null]) {
    reply = () => ({ data: { ...incident, assignedTo } });
    await mutate({ kind: "assignment", target, assignedTo });
    assert.equal(calls.at(-1).method, "put");
    assert.deepEqual(body(), { assignedTo });
  }
});

test("forward transitions invalidate detail, lists and timeline without touching other incidents", async () => {
  const affected = [keys.detail(id), keys.list(emptyFilters, 0), [...keys.timeline(id), 0]];
  const other = keys.detail(uuid());
  for (const key of [...affected, other]) client.setQueryData(key, {});
  reply = () => ({ data: { ...incident, status: "INVESTIGATING", investigatingAt: at } });
  await mutate({ kind: "status", target, next: "INVESTIGATING" });
  assert.deepEqual(body(), { status: "INVESTIGATING" });
  assert.ok(affected.every(stale));
  assert.equal(stale(other), false);
  await assert.rejects(writeIncident(scope, { kind: "status", target: { id, status: "MITIGATED" }, next: "OPEN" }));
  assert.equal(calls.length, 1);
});

test("409 refreshes authoritative incident state and explains association conflicts", async () => {
  const linked = [...keys.alerts(id), 0];
  for (const key of [keys.detail(id), linked]) client.setQueryData(key, {});
  reply = () => ({ status: 409 });
  await assert.rejects(mutate({ kind: "link", target, alertId: uuid() }), /another incident/);
  assert.ok(stale(linked) && stale(keys.detail(id)));
});

test("resolved incidents allow historical notes while rejecting status, metadata, assignment and links", async () => {
  const target = { id, status: "RESOLVED" };
  for (const kind of ["status", "edit", "assignment", "link"]) {
    await assert.rejects(writeIncident(scope, { kind, target }), e => e.status === 409);
  }
  assert.equal(calls.length, 0);
  const event = { id: uuid(), incidentId: id, actorId: actor, actorType: "USER", message: "Historical note",
    eventType: "NOTE_ADDED", occurredAt: at, createdAt: at };
  reply = () => ({ data: event, status: 201 });
  await mutate({ kind: "note", target, message: event.message });
  assert.deepEqual(body(), { message: event.message });
  reply = () => ({ data: page(event) });
  assert.deepEqual((await timeline(scope, id, 0)).items, [event]);
  assert.equal(calls.at(-1).url, "/api/v1/incidents/" + id + "/timeline");
});

test("association only sends alertId and handles both new and existing references", async () => {
  const link = { id: uuid(), incidentId: id, alertId: uuid(), serviceId: uuid(), linkedBy: actor, linkedAt: at };
  for (const status of [201, 200]) {
    reply = () => ({ data: link, status });
    const result = await mutate({ kind: "link", target, alertId: link.alertId });
    assert.equal(result.message.includes("already"), status === 200);
    assert.deepEqual(body(), { alertId: link.alertId });
  }
  reply = () => ({ data: page(link) });
  assert.deepEqual((await associations(scope, id, 0)).items, [link]);
  assert.equal(calls.length, 3);
});

test("viewer cannot send mutations", async () => {
  useAuthStore.setState({ organization: { id: tenant, role: "VIEWER" } });
  for (const kind of ["create", "edit", "status", "assignment", "link", "note"]) {
    await assert.rejects(writeIncident({ ...scope, auth: captureApiScope() }, { kind, target }), e => e.status === 403);
  }
  assert.equal(calls.length, 0);
});

test("late writes after workspace switches cannot restore private data", async () => {
  client.setQueryData(keys.detail(id), incident);
  reply = () => {
    useAuthStore.setState({ organization: { id: uuid(), role: "ADMIN" } });
    return { data: incident };
  };
  await assert.rejects(mutate({ kind: "edit", target, values }), SessionScopeError);
  assert.equal(client.getQueryCache().getAll().length, 0);
});

test("incident reads use foreground polling and respect shared Retry-After", async () => {
  const policy = alertPolling(scope);
  assert.equal(policy.refetchIntervalInBackground, false);
  const delay = () => policy.refetchInterval({ state: { error: null } });
  assert.equal(delay(), 15000);
  reply = () => ({ status: 429, headers: { "retry-after": "60" } });
  await assert.rejects(getIncident(scope, id));
  assert.ok(delay() > 55000);
  await assert.rejects(listIncidents(scope, emptyFilters, 0), e => e.status === 429);
  assert.equal(calls.length, 1);
});
