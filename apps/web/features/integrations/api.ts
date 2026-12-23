import { z } from "zod";
import { apiConfig } from "@/config/api";
import { request, slice, type MonitoringScope } from "@/features/monitoring/api/services";
import { pageParams } from "@/features/monitoring/inputs";
import { assertApiScope } from "@/lib/api/client";
import { ApiError, SessionScopeError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import { integrationSchema, metadataSchema, type IssueOperation } from "./contracts";

const root = "/api/v1/alert-integrations";
const path = (id: string) => root + "/" + z.uuid().parse(id).toLowerCase();

export function webhookUrl(id: string) {
  return apiConfig.baseUrl + path(id) + "/events";
}

function requireAdmin(scope: MonitoringScope) {
  assertApiScope(scope.auth);
  const org = useAuthStore.getState().organization;
  if (org?.id !== scope.workspaceId) throw new SessionScopeError();
  if (org.role !== "OWNER" && org.role !== "ADMIN") throw new ApiError("Administrator access required.", 403);
}

export async function listIntegrations(scope: MonitoringScope, page: number, signal?: AbortSignal) {
  const response = await request(scope, { url: root, params: pageParams(page), signal });
  return slice(metadataSchema).parse(response.data);
}

export async function getIntegration(scope: MonitoringScope, id: string, signal?: AbortSignal) {
  const response = await request(scope, { url: path(id), signal });
  const item = metadataSchema.parse(response.data);
  if (item.id !== id.toLowerCase()) throw new ApiError("Couldn’t verify the integration.");
  return item;
}

export async function disableIntegration(scope: MonitoringScope, id: string) {
  requireAdmin(scope);
  const response = await request(scope, { url: path(id), method: "DELETE" });
  if (response.status !== 204) throw new ApiError("Disablement could not be confirmed.");
}

// This call must stay outside query and mutation functions. Never pass the response to a cache.
export async function issueCredential(scope: MonitoringScope, operation: IssueOperation, signal: AbortSignal) {
  requireAdmin(scope);
  const create = operation.kind === "create";
  const response = await request(scope, {
    method: "POST", signal, url: create ? root : path(operation.id) + "/rotate-token",
    data: create ? integrationSchema.parse(operation.values) : undefined,
  });
  requireAdmin(scope);
  if (signal.aborted) throw new SessionScopeError();
  const metadata = metadataSchema.safeParse(response.data?.integration);
  const token = response.data?.token;
  if (response.status !== (create ? 201 : 200) || !metadata.success || !metadata.data.enabled ||
      (create ? metadata.data.serviceId !== operation.values.serviceId.toLowerCase() : metadata.data.id !== operation.id.toLowerCase()) ||
      typeof token !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(token)) {
    throw new ApiError("The credential response could not be verified.");
  }
  return { integration: metadata.data, token };
}
