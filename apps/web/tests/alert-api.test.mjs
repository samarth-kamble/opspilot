import { after, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { AxiosError } from "axios";
import { QueryClient } from "@tanstack/react-query";
import { api, captureApiScope } from "@/lib/api/client";
import { publicApi } from "@/lib/api/http";
import { ApiError, SessionScopeError } from "@/lib/api/errors";
import { bindAuthCache } from "@/lib/auth/query-cache";
import { getSessionManager } from "@/lib/auth/session";
import { useAuthStore } from "@/stores/auth-store";
import { login } from "@/features/auth/api/auth-api";
import * as alerts from "@/features/alerts/api";
import { alertKeys, alertPolling, acknowledgementOptions } from "@/features/alerts/hooks";
import * as integrations from "@/features/integrations/api";
import { integrationKeys, issueOnce } from "@/features/integrations/hooks";
import { integrationSchema } from "@/features/integrations/contracts";

const uuid = () => crypto.randomUUID();
const user = { id: uuid(), name: "Operator", email: "operator@example.test", emailVerified: true };
const id = uuid(), tenant = uuid(), serviceId = uuid(), at = "2026-12-20T08:00:00.123456Z";
const alert = { id, serviceId, serviceName: "Test service", title: "Test condition", source: "EXTERNAL_WEBHOOK",
  status: "FIRING", severity: "INFO", alertType: "EXTERNAL_CONDITION", description: null, occurrenceCount: 1,
  createdAt: at, updatedAt: at, firstSeenAt: at, lastSeenAt: at, acknowledged: false, acknowledgedAt: null,
  acknowledgedBy: null, resolutionReason: null, resolvedAt: null, opening: { eventType: "EXTERNAL_FIRING", observedAt: at } };
const input = { serviceId, name: "Test hook", type: "GENERIC_WEBHOOK" };
const integration = { ...input, id, enabled: true, createdAt: at, updatedAt: at, rotatedAt: null };
const token = "t".repeat(43);
const empty = { status: "", severity: "", serviceId: "", source: "", acknowledged: "", from: "", to: "" };
const page = item => ({ items: [item], page: 0, size: 20, hasNext: false });
const storage = new Map(), events = new EventTarget(), calls = [];
globalThis.window = { localStorage: { getItem: key => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value) },
  addEventListener: events.addEventListener.bind(events), removeEventListener: events.removeEventListener.bind(events) };
Object.defineProperty(globalThis, "navigator", { configurable: true, value: { locks: { request: (_name, _options, run) => run() } } });
let reply, scope, jwt;
const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
const unbind = bindAuthCache(useAuthStore, client);
api.defaults.adapter = publicApi.defaults.adapter = async config => {
  calls.push(config);
  const response = { config, status: 200, statusText: "Test", headers: {}, ...await reply(config) };
  if (response.status >= 400) throw new AxiosError("failed", "ERR_BAD_RESPONSE", config, {}, response);
  return response;
};

beforeEach(async () => {
  client.clear();
  const claims = { sub: user.id, sid: uuid(), role: "OWNER", org_id: tenant, exp: Math.floor(Date.now() / 1000) + 900 };
  jwt = "e30." + Buffer.from(JSON.stringify(claims)).toString("base64url") + ".fixture";
  reply = () => ({ data: { user, accessToken: jwt, tokenType: "Bearer", expiresIn: 900 } });
  await login({ email: user.email, password: "disposable fixture password" });
  scope = { workspaceId: tenant, auth: captureApiScope() };
  calls.length = 0;
});
after(() => { client.clear(); unbind(); getSessionManager().dispose(); });

test("alert parameters omit empty filters and preserve UTC inclusive and exclusive bounds", () => {
  assert.deepEqual(alerts.alertParams(empty, 0), { page: 0, size: 20 });
  const filters = { status: "FIRING", severity: "HIGH", serviceId, source: "HEALTH_CHECK", acknowledged: "false",
    from: "2026-10-01T00:00", to: "2026-10-01T12:30" };
  assert.deepEqual(alerts.alertParams(filters, 1000), { ...filters, page: 1000, size: 20, acknowledged: false,
    from: "2026-10-01T00:00:00.000Z", to: "2026-10-01T12:30:00.000Z" });
  for (const bad of [-1, 1.5, 1001]) assert.throws(() => alerts.alertParams(empty, bad));
  for (const from of [filters.to, "1969-01-01T00:00", "2026-02-30T12:00"]) {
    assert.throws(() => alerts.alertParams({ ...filters, from }, 0));
  }
});

test("alert list, detail and occurrences use scoped Gateway requests with cancellation", async () => {
  const signal = new AbortController().signal;
  const occurrence = { id: uuid(), ...alert.opening, httpStatusCode: null, errorType: null };
  reply = ({ url }) => ({ data: url.endsWith("/occurrences") ? page(occurrence) : url.endsWith(id) ? alert : page(alert) });
  assert.equal((await alerts.listAlerts(scope, empty, 0, signal)).items[0].severity, "INFO");
  assert.deepEqual(await alerts.getAlert(scope, id, signal), alert);
  assert.deepEqual((await alerts.listOccurrences(scope, id, 0, signal)).items[0], occurrence);
  assert.deepEqual(calls.map(c => c.url), ["/api/v1/alerts", "/api/v1/alerts/" + id, "/api/v1/alerts/" + id + "/occurrences"]);
  assert(calls.every(c => c.signal === signal && c.headers.get("Authorization") === "Bearer " + jwt));
  reply = () => ({ data: { ...alert, id: uuid() } });
  await assert.rejects(alerts.getAlert(scope, id), /verify/);
});

test("confirmed acknowledgements retain server actor and timestamps, invalidate both views and clear through POST", async () => {
  const keys = alertKeys(scope), list = keys.list(empty, 0);
  client.setQueryData(list, page(alert));
  const options = acknowledgementOptions(scope, client);
  const acknowledged = { ...alert, acknowledged: true, acknowledgedAt: at, acknowledgedBy: user.id };
  reply = () => ({ data: acknowledged });
  const result = await options.mutationFn(alert);
  assert.deepEqual(result, acknowledged);
  assert.deepEqual(client.getQueryData(keys.detail(id)), acknowledged);
  for (const key of [list, keys.detail(id)]) assert(client.getQueryState(key).isInvalidated);
  reply = () => ({ data: alert });
  assert.equal((await options.mutationFn(result)).acknowledged, false);
  assert.deepEqual(calls.map(c => [c.method, c.url, c.data]), ["acknowledge", "unacknowledge"]
    .map(action => ["post", "/api/v1/alerts/" + id + "/" + action, undefined]));
  assert.equal(options.retry, false);
});

test("409 refreshes alert and list without applying optimistic state", async () => {
  const keys = alertKeys(scope);
  client.setQueryData(keys.list(empty, 0), page(alert));
  client.setQueryData(keys.detail(id), alert);
  reply = () => ({ status: 409 });
  await assert.rejects(acknowledgementOptions(scope, client).mutationFn(alert), /changed or resolved/);
  for (const key of [keys.list(empty, 0), keys.detail(id)]) assert(client.getQueryState(key).isInvalidated);
  assert.equal(client.getQueryData(keys.detail(id)).acknowledged, false);
});

test("workspace and session changes separate keys, clear data and reject late responses", async () => {
  const other = { ...scope, workspaceId: uuid() };
  assert.notDeepEqual(alertKeys(scope).detail(id), alertKeys(other).detail(id));
  assert.notDeepEqual(integrationKeys(scope).list(0), integrationKeys(other).list(0));
  client.setQueryData(alertKeys(scope).detail(id), alert);
  await assert.rejects(integrations.listIntegrations(other, 0), SessionScopeError);
  assert.equal(calls.length, 0);
  reply = () => {
    useAuthStore.setState({ organization: { id: other.workspaceId, role: "OWNER" } });
    return { data: alert };
  };
  await assert.rejects(alerts.getAlert(scope, id), SessionScopeError);
  assert.equal(client.getQueryCache().getAll().length, 0);
});

test("integration reads strip secrets, disabling is DELETE and the machine URL is display-only", async () => {
  const extra = { ...integration, token };
  reply = ({ url, method }) => method === "delete" ? { status: 204 } : { data: url.endsWith(id) ? extra : page(extra) };
  assert.deepEqual((await integrations.listIntegrations(scope, 0)).items[0], integration);
  assert.deepEqual(await integrations.getIntegration(scope, id), integration);
  await integrations.disableIntegration(scope, id);
  assert.deepEqual(calls.map(c => [c.method, c.url]), [["get", "/api/v1/alert-integrations"],
    ["get", "/api/v1/alert-integrations/" + id], ["delete", "/api/v1/alert-integrations/" + id]]);
  assert(integrations.webhookUrl(id).endsWith("/api/v1/alert-integrations/" + id + "/events"));
  for (const name of ["bad\0name", "bad\ud800"]) assert(!integrationSchema.safeParse({ ...input, name }).success);
});

test("one-time creation and rotation disclose only through the callback, never through query or mutation state", async () => {
  const keys = integrationKeys(scope);
  client.setQueryData(keys.list(0), page(integration));
  for (const op of [{ kind: "create", values: input }, { kind: "rotate", id }]) {
    reply = () => ({ status: op.kind === "create" ? 201 : 200, data: { integration: { ...integration, token }, token } });
    let disclosed;
    const result = await issueOnce(client, scope, op, new AbortController().signal, value => { disclosed = value; });
    assert.equal(disclosed, token);
    assert.equal(result, undefined);
    assert.deepEqual(client.getQueryData(keys.detail(id)), integration);
    assert(client.getQueryState(keys.list(0)).isInvalidated);
    assert.equal(client.getMutationCache().getAll().length, 0);
    assert(!JSON.stringify(client.getQueriesData({})).includes(token));
    assert(!JSON.stringify([...storage]).includes(token));
  }
  assert.deepEqual(calls.map(c => c.url), ["/api/v1/alert-integrations", "/api/v1/alert-integrations/" + id + "/rotate-token"]);
  assert.deepEqual(JSON.parse(calls[0].data), input);
  assert.equal(calls[1].data, undefined);
});

test("cancelled or stale credential operations never disclose or repopulate metadata", async () => {
  for (const stale of [false, true]) {
    const controller = new AbortController();
    reply = () => {
      if (stale) useAuthStore.setState({ organization: { id: uuid(), role: "OWNER" } });
      else controller.abort();
      return { data: { integration, token } };
    };
    await assert.rejects(issueOnce(client, scope, { kind: "rotate", id }, controller.signal, assert.fail), SessionScopeError);
    assert.equal(client.getQueryCache().getAll().length, 0);
  }
});

test("lost or malformed issuance responses invalidate metadata without replay or leaking the response", async () => {
  const list = integrationKeys(scope).list(0);
  for (const status of [502, 200]) {
    client.setQueryData(list, page(integration));
    reply = () => ({ status, data: { token, integration: { ...integration, id: uuid() } } });
    await assert.rejects(issueOnce(client, scope, { kind: "rotate", id }, new AbortController().signal, assert.fail),
      e => e.message.includes("can’t be recovered") && !e.message.includes(token));
    assert(client.getQueryState(list).isInvalidated);
  }
  assert.equal(calls.length, 2);
});

test("resolved alerts and unauthorized roles cannot send writes", async () => {
  await assert.rejects(alerts.changeAcknowledgement(scope, { ...alert, status: "RESOLVED" }), e => e.status === 409);
  for (const role of ["ENGINEER", "VIEWER"]) {
    useAuthStore.setState({ organization: { id: tenant, role } });
    const current = { ...scope, auth: captureApiScope() };
    await assert.rejects(integrations.disableIntegration(current, id), e => e.status === 403);
    await assert.rejects(integrations.issueCredential(current, { kind: "create", values: input }, new AbortController().signal),
      e => e.status === 403);
    if (role === "VIEWER") await assert.rejects(alerts.changeAcknowledgement(current, alert), e => e.status === 403);
  }
  assert.equal(calls.length, 0);
});

test("foreground polling backs off on failures and respects shared Retry-After", async () => {
  const policy = alertPolling(scope);
  assert.equal(policy.refetchIntervalInBackground, false);
  const delay = error => policy.refetchInterval({ state: { error } });
  assert.equal(delay(null), 15000);
  assert.equal(delay(new ApiError("access", 403)), false);
  assert.equal(delay(new ApiError("offline", 500)), 30000);
  reply = () => ({ status: 429, headers: { "retry-after": "60" } });
  await assert.rejects(alerts.listAlerts(scope, empty, 0));
  assert(delay(null) > 55000);
  await assert.rejects(integrations.listIntegrations(scope, 0), e => e.status === 429);
  assert.equal(calls.length, 1);
});
