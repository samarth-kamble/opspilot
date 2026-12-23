import { z } from "zod";
import { api, assertApiScope, type ScopedRequestConfig } from "@/lib/api/client";
import { ApiError, SessionScopeError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import type { HealthConfigurationInput, ServiceDetailsInput } from "../schemas/service";
import { checkMethods, environments, healthStatuses, serviceTypes, type HistoryParams, type ServiceListParams } from "../types/contracts";

const root = "/api/v1/services";
const timestamp = z.iso.datetime();
const count = z.number().int().nonnegative();
const service = z.object({
  id: z.uuid(), organizationId: z.uuid(), name: z.string(), slug: z.string(), description: z.string().nullable(),
  environment: z.enum(environments), serviceType: z.enum(serviceTypes), baseUrl: z.string().nullable(), active: z.boolean(),
});
const health = z.object({
  serviceId: z.uuid(), status: z.enum(healthStatuses), consecutiveFailures: count, consecutiveSuccesses: count,
  lastCheckedAt: timestamp.nullable(), lastSuccessAt: timestamp.nullable(), lastFailureAt: timestamp.nullable(),
  lastResponseTimeMs: count.nullable(),
});
const configuration = z.object({
  serviceId: z.uuid(), endpointUrl: z.string(), method: z.enum(checkMethods), expectedStatusMin: count, expectedStatusMax: count,
  intervalSeconds: count, timeoutMs: count, failureThreshold: count, recoveryThreshold: count, enabled: z.boolean(),
});
const observation = z.object({
  id: z.uuid(), serviceId: z.uuid(), checkedAt: timestamp,
  outcomeKind: z.enum(["SUCCESS", "TARGET_FAILURE", "INTERNAL_FAILURE", "SECURITY_REJECTED"]),
  statusCode: count.nullable(), responseTimeMs: count.nullable(),
  errorType: z.enum(["TIMEOUT", "CONNECTION_FAILURE", "DNS_FAILURE", "HTTP_ERROR", "TLS_ERROR", "SECURITY_BLOCKED",
    "INVALID_CONFIGURATION", "CAPACITY_EXCEEDED", "INTERNAL_ERROR"]).nullable(),
});
export const slice = <T extends z.ZodType>(item: T) => z.object({
  items: z.array(item), page: count, size: count, hasNext: z.boolean(),
});

export type MonitoringScope = { workspaceId: string; auth: string };
export type ServiceUpdate = Partial<Omit<ServiceDetailsInput, "description" | "baseUrl"> & {
  description: string | null; baseUrl: string | null;
}>;

// One cooldown for the current Monitoring scope. Changing workspaces discards it.
let cooldown: { auth: string; until: number } | undefined;

export function monitoringWait(scope: MonitoringScope, now = Date.now()) {
  return cooldown?.auth === scope.auth ? Math.max(0, cooldown.until - now) : 0;
}

function path(id: string) {
  return root + "/" + z.uuid().parse(id).toLowerCase();
}

export async function request(scope: MonitoringScope, options: Omit<ScopedRequestConfig, "expectedScope">) {
  assertApiScope(scope.auth);
  if (useAuthStore.getState().organization?.id !== scope.workspaceId) throw new SessionScopeError();
  const remaining = monitoringWait(scope);
  if (remaining > 0) {
    throw new ApiError("Too many requests. Wait before trying again.", 429, undefined, Math.ceil(remaining / 1000));
  }
  try {
    const config: ScopedRequestConfig = { ...options, expectedScope: scope.auth };
    const response = await api.request(config);
    assertApiScope(scope.auth);
    return response;
  } catch (error) {
    assertApiScope(scope.auth);
    if (error instanceof ApiError && (error.status === 429 || (error.status === 503 && error.retryAfter))) {
      cooldown = { auth: scope.auth, until: Math.max(cooldown?.auth === scope.auth ? cooldown.until : 0,
        Date.now() + (error.retryAfter ?? 15) * 1000) };
    }
    throw error;
  }
}

function verifiedService(data: unknown, scope: MonitoringScope, expectedId?: string) {
  const result = service.parse(data);
  if (result.organizationId !== scope.workspaceId || (expectedId && result.id !== expectedId.toLowerCase())) {
    throw new SessionScopeError();
  }
  return result;
}

function verifiedDetail<T extends { serviceId: string }>(data: T, id: string) {
  if (data.serviceId !== id.toLowerCase()) throw new SessionScopeError();
  return data;
}

export async function listServices(scope: MonitoringScope, params: ServiceListParams, signal?: AbortSignal) {
  const { data } = await request(scope, { url: root, params, signal });
  const page = slice(service).parse(data);
  if (page.items.some((item) => item.organizationId !== scope.workspaceId)) throw new SessionScopeError();
  return page;
}

export async function getService(scope: MonitoringScope, id: string, signal?: AbortSignal) {
  const { data } = await request(scope, { url: path(id), signal });
  return verifiedService(data, scope, id);
}

export async function registerService(scope: MonitoringScope, values: ServiceDetailsInput) {
  const { data, headers } = await request(scope, { method: "POST", url: root, data: {
    ...values, description: values.description || null, baseUrl: values.baseUrl || null,
  } });
  const result = verifiedService(data, scope);
  // The body provides the confirmed ID. Never follow an arbitrary Location header.
  if (headers.location != null && headers.location !== path(result.id)) {
    throw new ApiError("The service response could not be confirmed.");
  }
  return result;
}

export async function updateService(scope: MonitoringScope, id: string, data: ServiceUpdate) {
  const response = await request(scope, { method: "PATCH", url: path(id), data });
  return verifiedService(response.data, scope, id);
}

export async function deactivateService(scope: MonitoringScope, id: string) {
  await request(scope, { method: "DELETE", url: path(id) });
}

export async function getConfiguration(scope: MonitoringScope, id: string, signal?: AbortSignal) {
  try {
    const { data } = await request(scope, { url: path(id) + "/health-check", signal });
    return verifiedDetail(configuration.parse(data), id);
  } catch (error) {
    // Call only after successfully loading this service's tenant-scoped details.
    if (error instanceof ApiError && error.status === 404) return null;
    throw error;
  }
}

export async function configureService(scope: MonitoringScope, id: string, data: HealthConfigurationInput) {
  const response = await request(scope, { method: "PUT", url: path(id) + "/health-check", data });
  return verifiedDetail(configuration.parse(response.data), id);
}

export async function getHealth(scope: MonitoringScope, id: string, signal?: AbortSignal) {
  const { data } = await request(scope, { url: path(id) + "/health", signal });
  return verifiedDetail(health.parse(data), id);
}

async function changeMonitoring(scope: MonitoringScope, id: string, action: "pause" | "resume") {
  const { data } = await request(scope, { method: "POST", url: path(id) + "/" + action });
  return verifiedDetail(health.parse(data), id);
}
export const pauseService = (scope: MonitoringScope, id: string) => changeMonitoring(scope, id, "pause");
export const resumeService = (scope: MonitoringScope, id: string) => changeMonitoring(scope, id, "resume");

export async function getHistory(scope: MonitoringScope, id: string, params: HistoryParams, signal?: AbortSignal) {
  const { data } = await request(scope, { url: path(id) + "/health/history", params, signal });
  const page = slice(observation).parse(data);
  if (page.items.some((item) => item.serviceId !== id.toLowerCase())) throw new SessionScopeError();
  return page;
}
