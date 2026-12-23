"use client";

import { createContext, useContext } from "react";
import { mutationOptions, useMutation, useQuery, useQueryClient, type QueryClient, type UseQueryResult } from "@tanstack/react-query";
import type { SettingsData } from "@/components/layouts/settings/settings-controls";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { assertApiScope, captureApiScope } from "@/lib/api/client";
import { ApiError, SessionScopeError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import * as services from "../api/services";
import type { HealthConfigurationInput, ServiceDetailsInput } from "../schemas/service";
import type { HistoryParams, ServiceListParams } from "../types/contracts";

export function monitoringKeys(scope: services.MonitoringScope) {
  const root = ["monitoring", scope.workspaceId, scope.auth] as const;
  const lists = [...root, "lists"] as const;
  const detail = (id: string) => [...root, "service", id] as const;
  return {
    lists,
    list: ({ page, ...filters }: ServiceListParams) => [...lists, filters, page] as const,
    detail,
    service: (id: string) => [...detail(id), "details"] as const,
    configuration: (id: string) => [...detail(id), "configuration"] as const,
    health: (id: string) => [...detail(id), "health"] as const,
    histories: (id: string) => [...detail(id), "history"] as const,
    history: (id: string, { page, ...filters }: HistoryParams) => [...detail(id), "history", filters, page] as const,
  };
}

export function pollingInterval(scope: services.MonitoringScope, interval: number, error?: unknown, now = Date.now()) {
  if (error instanceof ApiError && error.status > 0 && error.status < 500 && error.status !== 429) return false;
  const throttle = services.monitoringWait(scope, now);
  if (error) return Math.min(2 ** 31 - 1, Math.max(30_000, throttle || (error instanceof ApiError ? (error.retryAfter ?? 0) * 1000 : 0)));
  return Math.min(2 ** 31 - 1, Math.max(interval, throttle));
}

export function samePageSeries(a: readonly unknown[], b: readonly unknown[]) {
  return a.length === b.length && JSON.stringify(a.slice(0, -1)) === JSON.stringify(b.slice(0, -1));
}

export function useMonitoringScope() {
  const { id, role } = useWorkspace();
  const enabled = useAuthStore((state) => state.status === "authenticated" &&
    state.organization?.id === id && state.organization.role === role);
  return { scope: { workspaceId: id, auth: captureApiScope() }, enabled };
}

const activeReads = { gcTime: 120_000, refetchIntervalInBackground: false } as const;

export function useServices(params: ServiceListParams, paused = false) {
  const { scope, enabled } = useMonitoringScope();
  const queryKey = monitoringKeys(scope).list(params);
  return useQuery({ ...activeReads, queryKey, enabled: enabled && !paused, staleTime: 15_000,
    queryFn: ({ signal }) => services.listServices(scope, params, signal),
    refetchInterval: (query) => pollingInterval(scope, 15_000, query.state.error),
    placeholderData: (data, previous) => previous && samePageSeries(queryKey, previous.queryKey) ? data : undefined,
  });
}

export function useServiceDetails(id: string) {
  const { scope, enabled } = useMonitoringScope();
  const keys = monitoringKeys(scope);
  const serviceQuery = useQuery({ ...activeReads, queryKey: keys.service(id), enabled, staleTime: 60_000,
    queryFn: ({ signal }) => services.getService(scope, id, signal),
  });
  const available = enabled && serviceQuery.data != null && !isAccessError(serviceQuery.error);
  const configuration = useQuery({ ...activeReads, queryKey: keys.configuration(id), enabled: available, staleTime: 60_000,
    queryFn: ({ signal }) => services.getConfiguration(scope, id, signal),
  });
  const health = useQuery({ ...activeReads, queryKey: keys.health(id), enabled: available, staleTime: 5_000,
    queryFn: ({ signal }) => services.getHealth(scope, id, signal),
    refetchInterval: (query) => serviceQuery.data?.active === false ? false : pollingInterval(scope, 5_000, query.state.error),
  });
  return { id, serviceQuery, configuration, health, available };
}

export const ServiceDetailsContext = createContext<ReturnType<typeof useServiceDetails> | null>(null);

export function useServiceDetailContext() {
  const detail = useContext(ServiceDetailsContext);
  if (!detail) throw new Error("Service details are unavailable.");
  return detail;
}

export function useHealthHistory(id: string, params: HistoryParams, active: boolean, available: boolean) {
  const { scope, enabled } = useMonitoringScope();
  const queryKey = monitoringKeys(scope).history(id, params);
  return useQuery({ ...activeReads, queryKey, enabled: enabled && available, staleTime: 15_000,
    queryFn: ({ signal }) => services.getHistory(scope, id, params, signal),
    refetchInterval: (query) => active && !params.to && params.page === 0 ? pollingInterval(scope, 15_000, query.state.error) : false,
    placeholderData: (data, previous) => previous && samePageSeries(queryKey, previous.queryKey) ? data : undefined,
  });
}

export function isAccessError(error: unknown) {
  return error instanceof SessionScopeError || (error instanceof ApiError && [401, 403, 404].includes(error.status));
}

export function queryView<T>(query: UseQueryResult<T>, resource = "service"): SettingsData<T> {
  if (query.data !== undefined && !isAccessError(query.error)) return { status: "ready", data: query.data };
  if (query.isError) {
    const { error } = query;
    return { status: "error",
      message: error instanceof ApiError
        ? error.status === 404 ? `This ${resource} isn’t available in this workspace.`
          : error.status === 403 ? "You don’t have permission to view this resource." : error.message
        : undefined,
      retry: isAccessError(error) ? undefined : () => { void query.refetch(); },
    };
  }
  return { status: "loading" };
}

type Operation =
  | { kind: "register"; values: ServiceDetailsInput }
  | { kind: "update"; id: string; values: services.ServiceUpdate }
  | { kind: "configure"; id: string; values: HealthConfigurationInput }
  | { kind: "pause" | "resume" | "deactivate"; id: string };

export async function invalidate(client: QueryClient, scope: services.MonitoringScope, keys: readonly (readonly unknown[])[]) {
  await Promise.all(keys.map((queryKey) => client.cancelQueries({ queryKey })));
  assertApiScope(scope.auth);
  for (const queryKey of keys) void client.invalidateQueries({ queryKey });
}

export function monitoringMutationOptions(scope: services.MonitoringScope, client: QueryClient) {
  const keys = monitoringKeys(scope);
  return mutationOptions({
    retry: false,
    async mutationFn(operation: Operation) {
      assertApiScope(scope.auth);
      if (operation.kind === "register") {
        const created = await services.registerService(scope, operation.values);
        assertApiScope(scope.auth);
        client.setQueryData(keys.service(created.id), created);
        await invalidate(client, scope, [keys.lists]);
        return created;
      }

      const { id } = operation;
      switch (operation.kind) {
        case "update": {
          const updated = await services.updateService(scope, id, operation.values);
          await client.cancelQueries({ queryKey: keys.service(id) });
          assertApiScope(scope.auth);
          client.setQueryData(keys.service(id), updated);
          await invalidate(client, scope, [keys.lists]);
          return updated;
        }
        case "configure": {
          const configured = await services.configureService(scope, id, operation.values);
          await client.cancelQueries({ queryKey: keys.configuration(id) });
          assertApiScope(scope.auth);
          client.setQueryData(keys.configuration(id), configured);
          await invalidate(client, scope, [keys.lists, keys.health(id), keys.histories(id)]);
          return;
        }
        case "pause":
        case "resume": {
          const change = operation.kind === "pause" ? services.pauseService : services.resumeService;
          const health = await change(scope, id);
          await client.cancelQueries({ queryKey: keys.health(id) });
          assertApiScope(scope.auth);
          client.setQueryData(keys.health(id), health);
          await invalidate(client, scope, [keys.lists, keys.configuration(id), keys.histories(id)]);
          return;
        }
        case "deactivate":
          await services.deactivateService(scope, id);
          await invalidate(client, scope, [keys.lists, keys.detail(id)]);
      }
    },
  });
}

export function useMonitoringMutation() {
  const { scope } = useMonitoringScope();
  const client = useQueryClient();
  return { scope, ...useMutation(monitoringMutationOptions(scope, client)) };
}

// Fetch a single service page on demand. Historical filters may include inactive services.
export function useServiceChoices(page: number, includeInactive: boolean, active = true) {
  const { enabled, scope } = useMonitoringScope();
  const params = { page, size: 20, includeInactive };
  const query = useQuery({ ...activeReads, enabled: enabled && active, queryKey: monitoringKeys(scope).list(params),
    staleTime: 60_000, queryFn: ({ signal }) => services.listServices(scope, params, signal) });
  return {
    services: isAccessError(query.error) ? undefined : query.data?.items.filter((item) => includeInactive || item.active),
    page, hasNext: !!query.data?.hasNext && page < 1000,
    loading: query.isFetching, error: query.isError, retry: () => void query.refetch(),
  };
}
