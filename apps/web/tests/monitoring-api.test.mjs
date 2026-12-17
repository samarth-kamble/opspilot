import { after, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { AxiosError } from "axios";
import { QueryClient } from "@tanstack/react-query";
import { api, assertApiScope, captureApiScope } from "@/lib/api/client";
import { ApiError, SessionScopeError } from "@/lib/api/errors";
import { bindAuthCache } from "@/lib/auth/query-cache";
import { getSessionManager } from "@/lib/auth/session";
import { useAuthStore } from "@/stores/auth-store";
import { login } from "@/features/auth/api/auth-api";
import * as monitoring from "@/features/monitoring/api/services";
import { monitoringKeys, monitoringMutationOptions, pollingInterval, samePageSeries } from "@/features/monitoring/hooks/use-monitoring";
import { historyDateError, historyParams, serviceParams, servicePatch } from "@/features/monitoring/inputs";
import { registrationFlow } from "@/features/monitoring/registration";
import { healthDefaults } from "@/features/monitoring/schemas/service";
import { responseTimePoints } from "@/features/monitoring/components/service-overview";
import { publicApi } from "@/lib/api/http";

const timestamp = "2026-12-17T12:00:00.123456Z";
const id = crypto.randomUUID();
const tenant = crypto.randomUUID();
const user = { id: crypto.randomUUID(), name: "Fixture operator", email: "fixture@example.test", emailVerified: false };
const details = { name: "Fixture service", slug: "fixture-service", description: "", baseUrl: "", environment: "TEST", serviceType: "HTTP_API" };
const service = { ...details, id, organizationId: tenant, active: true, description: null, baseUrl: null };
const check = { ...healthDefaults, endpointUrl: "https://fixture.example.test/health" };
const config = { ...check, serviceId: id, enabled: true };
const health = { serviceId: id, status: "UNKNOWN", consecutiveFailures: 0, consecutiveSuccesses: 0, lastCheckedAt: null,
  lastSuccessAt: null, lastFailureAt: null, lastResponseTimeMs: null };
const observed = { id: crypto.randomUUID(), serviceId: id, checkedAt: timestamp, outcomeKind: "SECURITY_REJECTED",
  statusCode: null, responseTimeMs: null, errorType: "SECURITY_BLOCKED", success: false, executionId: null };
const slice = (items, page = 0) => ({ items, page, size: 20, hasNext: false });
const calls = [];
let reply;
let scope;
let token;

const events = new EventTarget();
const storage = new Map();
globalThis.window = { localStorage: { getItem: (key) => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value) },
  addEventListener: events.addEventListener.bind(events), removeEventListener: events.removeEventListener.bind(events) };
Object.defineProperty(globalThis, "navigator", { configurable: true, value: { locks: { request: (_name, _options, run) => run() } } });

async function adapter(options) {
  const call = { method: options.method, path: options.url, params: options.params,
    auth: options.headers.get("Authorization"), data: options.data ? JSON.parse(options.data) : undefined, signal: options.signal };
  calls.push(call);
  const result = { status: 200, statusText: "Fixture", headers: {}, config: options, ...(await reply(call)) };
  if (result.status >= 400) throw new AxiosError("fixture", "ERR_BAD_RESPONSE", options, {}, result);
  return result;
}
api.defaults.adapter = publicApi.defaults.adapter = adapter;
beforeEach(async () => {
  const claims = { sub: user.id, sid: crypto.randomUUID(), org_id: tenant, role: "OWNER", exp: Math.floor(Date.now() / 1000) + 900 };
  token = "e30." + Buffer.from(JSON.stringify(claims)).toString("base64url") + ".fixture";
  reply = () => ({ data: { user, accessToken: token, tokenType: "Bearer", expiresIn: 900 } });
  await login({ email: user.email, password: "disposable fixture password" });
  scope = { workspaceId: tenant, auth: captureApiScope() };
  calls.length = 0;
});
after(() => getSessionManager().dispose());

test("all eleven Monitoring requests use the protected Gateway client and verified response contracts", async () => {
  const root = "/api/v1/services", item = root + "/" + id;
  const filters = serviceParams({ search: " fixture ", environment: "TEST", serviceType: "HTTP_API", status: "UNKNOWN" }, 2);
  const range = historyParams({ from: "2026-12-01", to: "2026-12-15" }, 1);
  const signal = new AbortController().signal;
  reply = ({ path, method }) => {
    if (method === "delete") return { status: 204 };
    if (path === root && method === "post") return { status: 201, headers: { location: item }, data: service };
    if (path === root) return { data: slice([service], 2) };
    if (path.endsWith("/history")) return { data: slice([observed], 1) };
    if (path.endsWith("/health-check")) return { data: config };
    if (/\/(health|pause|resume)$/.test(path)) return { data: health };
    return { data: service };
  };
  assert.equal((await monitoring.listServices(scope, filters, signal)).page, 2);
  assert.equal((await monitoring.registerService(scope, details)).id, id);
  await monitoring.getService(scope, id, signal);
  await monitoring.updateService(scope, id, { description: null });
  await monitoring.deactivateService(scope, id);
  await monitoring.getConfiguration(scope, id, signal);
  await monitoring.configureService(scope, id, check);
  await monitoring.pauseService(scope, id);
  await monitoring.resumeService(scope, id);
  assert.equal((await monitoring.getHealth(scope, id, signal)).lastResponseTimeMs, null);
  const history = await monitoring.getHistory(scope, id, range, signal);
  assert.equal(history.items[0].outcomeKind, "SECURITY_REJECTED");
  assert.equal(history.items[0].executionId, undefined);
  assert.deepEqual(calls.map(({ method, path }) => method + " " + path), [
    "get " + root, "post " + root, "get " + item, "patch " + item, "delete " + item,
    "get " + item + "/health-check", "put " + item + "/health-check", "post " + item + "/pause",
    "post " + item + "/resume", "get " + item + "/health", "get " + item + "/health/history",
  ]);
  assert(calls.every(({ auth }) => auth === "Bearer " + token));
  assert(calls.filter(({ method }) => method === "get").every((call) => call.signal === signal));
  assert.deepEqual(calls[0].params, { page: 2, size: 20, search: "fixture", environment: "TEST", serviceType: "HTTP_API", status: "UNKNOWN" });
  assert.deepEqual(calls[10].params, { page: 1, size: 20, from: "2026-12-01T00:00:00.000Z", to: "2026-12-15T23:59:59.999Z" });
  assert.deepEqual(calls[1].data, { ...details, description: null, baseUrl: null });
  assert.deepEqual(calls[3].data, { description: null });
  assert.deepEqual(calls[6].data, check);
});

test("configuration 404 maps to no check while other ProblemDetails remain sanitized", async () => {
  reply = () => ({ status: 404, data: { detail: "A different organization or database detail" } });
  assert.equal(await monitoring.getConfiguration(scope, id), null);
  await assert.rejects(monitoring.getService(scope, id), (error) => error.status === 404 && !error.message.includes("database"));
  reply = () => ({ status: 409, data: { detail: "A service with that slug already exists." } });
  await assert.rejects(monitoring.registerService(scope, details), (error) => !!error.fields.slug);
  reply = () => ({ status: 503, data: { detail: "Private upstream name" } });
  await assert.rejects(monitoring.configureService(scope, id, check), (error) => error.status === 503 && !error.message.includes("Private"));
});

test("invalid registrations and unexpected upstream locations cannot be followed", async () => {
  reply = () => ({ status: 201, headers: { location: "http://upstream.invalid/private" }, data: service });
  await assert.rejects(monitoring.registerService(scope, details), ApiError);
  assert.equal(calls.length, 1);
  reply = () => ({ data: { ...service, organizationId: crypto.randomUUID() } });
  await assert.rejects(monitoring.getService(scope, id), SessionScopeError);
  reply = () => ({ data: service });
  assert.equal((await monitoring.getService(scope, id.toUpperCase())).id, id);
  assert.equal(calls.at(-1).path, "/api/v1/services/" + id);
});

test("rate limiting holds new operations until Retry-After and dependency outages back off polling", async () => {
  reply = () => ({ status: 429, headers: { "retry-after": "42" } });
  await assert.rejects(monitoring.getHealth(scope, id), (error) => error.retryAfter === 42);
  assert(pollingInterval(scope, 5000, new ApiError("Rate limited", 429)) >= 40000);
  await assert.rejects(monitoring.pauseService(scope, id), (error) => error.status === 429);
  assert.equal(calls.length, 1);
  assert.equal(pollingInterval(scope, 5000, new ApiError("Denied", 403)), false);
  assert.equal(pollingInterval({ ...scope, auth: "fresh" }, 5000, new ApiError("Unavailable", 503)), 30000);
});

test("only the same tenant, service and filter series may retain a previous page", () => {
  const keys = monitoringKeys(scope);
  const other = monitoringKeys({ workspaceId: crypto.randomUUID(), auth: "other" });
  assert(samePageSeries(keys.list({ page: 1, size: 20 }), keys.list({ page: 2, size: 20 })));
  assert(!samePageSeries(keys.list({ page: 1, size: 20 }), keys.list({ page: 2, size: 20, search: "changed" })));
  assert(!samePageSeries(keys.list({ page: 1, size: 20 }), other.list({ page: 2, size: 20 })));
  assert(!samePageSeries(keys.history(id, { page: 0, size: 20 }), keys.history(crypto.randomUUID(), { page: 1, size: 20 })));
  assert.equal(historyDateError({ from: "2026-01-01", to: "2026-04-10" }), "Choose an ordered date range of 90 days or fewer.");
});

test("Monitoring forwards abort signals and rejects workspace changes before dispatch or after a late response", async () => {
  const abort = new AbortController();
  let started;
  const waiting = new Promise((resolve) => { started = resolve; });
  reply = ({ signal }) => new Promise((resolve, reject) => {
    signal.addEventListener("abort", () => reject(new AxiosError("stopped", "ERR_CANCELED")), { once: true });
    started();
  });
  const cancelled = monitoring.getHealth(scope, id, abort.signal);
  await waiting;
  abort.abort();
  await assert.rejects(cancelled);

  const original = useAuthStore.getState().organization;
  let release, sent;
  const dispatch = new Promise((resolve) => { sent = resolve; });
  reply = () => new Promise((resolve) => { release = resolve; sent(); });
  const late = monitoring.updateService(scope, id, { name: "Stale" });
  await dispatch;
  useAuthStore.setState({ organization: { id: crypto.randomUUID(), role: "OWNER" } });
  useAuthStore.setState({ organization: original });
  release({ data: service });
  await assert.rejects(late, SessionScopeError);
  await assert.rejects(monitoring.deactivateService(scope, id), SessionScopeError);
  assert.equal(calls.length, 2);
});

test("confirmed writes invalidate the appropriate lists and detail queries and logout clears private cache", async () => {
  const client = new QueryClient();
  const unbind = bindAuthCache(useAuthStore, client);
  const keys = monitoringKeys(scope);
  const list = keys.list({ page: 0, size: 20 }), history = keys.history(id, { page: 0, size: 20 });
  client.setQueryData(list, slice([service]));
  client.setQueryData(history, slice([observed]));
  client.setQueryData(keys.configuration(id), config);
  reply = ({ path, method }) => method === "delete" ? { status: 204 } : { data: path.endsWith("health-check") ? config : health };
  const run = monitoringMutationOptions(scope, client).mutationFn;
  await run({ kind: "configure", id, values: check });
  assert.equal(client.getQueryState(list).isInvalidated, true);
  assert.equal(client.getQueryState(history).isInvalidated, true);
  await run({ kind: "pause", id });
  assert.deepEqual(client.getQueryData(keys.health(id)), health);
  assert.equal(client.getQueryState(keys.configuration(id)).isInvalidated, true);
  await run({ kind: "resume", id });
  await run({ kind: "deactivate", id });
  assert.deepEqual(servicePatch({ ...details, description: "" }, { description: true }), { description: null });
  getSessionManager().invalidate();
  assert.equal(client.getQueryCache().getAll().length, 0);
  unbind();
});

test("registration retries only configuration after a partial success and locks duplicate submissions", async () => {
  let writes = 0, configurations = 0, finish;
  const saving = new Promise((resolve) => { finish = resolve; });
  const flow = registrationFlow(async () => { writes++; await saving; return service; }, async (target) => {
    assert.equal(target,id);
    if (++configurations === 1) throw new ApiError("Bad check", 400);
  }, () => assertApiScope(scope.auth));
  const first = flow(details,check);
  assert.equal((await flow(details,check)).kind,"busy");
  finish();
  assert.equal((await first).kind,"partial");
  assert.equal((await flow(details,check)).kind,"complete");
  assert.equal(writes,1);
  assert.equal(configurations,2);
});

test("ambiguous registration locks POST, while a definitive conflict allows correction", async () => {
  let attempts = 0;
  const recover = registrationFlow(async () => { attempts++; throw new ApiError("Network"); },
    async () => assert.fail("Cannot configure an unconfirmed service"), () => {});
  assert.equal((await recover(details,check)).kind,"uncertain");
  assert.equal((await recover(details,check)).kind,"uncertain");
  assert.equal(attempts,1);

  const conflict = registrationFlow(async () => {
    if (++attempts === 2) throw new ApiError("Slug already used",409);
    return service;
  }, async () => {}, () => {});
  assert.equal((await conflict(details,check)).kind,"rejected");
  assert.equal((await conflict(details,check)).kind,"complete");
});

test("registration never configures a service after workspace scope changes", async () => {
  const flow = registrationFlow(async () => {
    useAuthStore.setState({ organization: { id: crypto.randomUUID(), role: "OWNER" } });
    return service;
  }, async () => assert.fail("Stale configuration attempted"), () => assertApiScope(scope.auth));
  await assert.rejects(flow(details,check), SessionScopeError);
});

test("chart points keep chronological target latency and preserve null gaps", () => {
  assert.deepEqual(responseTimePoints([
    { ...observed, outcomeKind: "TARGET_FAILURE", checkedAt: "2026-12-17T12:30:00Z" },
    { ...observed, outcomeKind: "SUCCESS", checkedAt: "2026-12-17T12:10:00Z", responseTimeMs: 24 },
    { ...observed, outcomeKind: "INTERNAL_FAILURE", checkedAt: "2026-12-17T12:20:00Z", responseTimeMs: 2000 },
  ]).map(({ ms }) => ms), [24, null]);
});
