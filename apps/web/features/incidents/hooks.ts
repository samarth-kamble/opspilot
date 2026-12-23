"use client";

import { createContext, useContext, useEffect, useRef, useState } from "react";
import { mutationOptions, useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { useRouter } from "next/navigation";
import { assertApiScope } from "@/lib/api/client";
import { ApiError, SessionScopeError, toApiError } from "@/lib/api/errors";
import { alertPolling } from "@/features/alerts/hooks";
import type { MonitoringScope } from "@/features/monitoring/api/services";
import { invalidate, queryView, useMonitoringScope } from "@/features/monitoring/hooks/use-monitoring";
import { workspacePath } from "@/features/organizations/workspace-route";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { associations, getIncident, listIncidents, timeline, writeIncident } from "./api";
import { filterError, type Filters, type Operation } from "./contracts";

export function incidentKeys(scope: MonitoringScope) {
  const root = ["incidents", scope.workspaceId, scope.auth] as const;
  const lists = [...root, "lists"] as const;
  return {
    lists, list: (filters: Filters, page: number) => [...lists, filters, page] as const,
    detail: (id: string) => [...root, "detail", id.toLowerCase()] as const,
    timeline: (id: string) => [...root, "timeline", id.toLowerCase()] as const,
    alerts: (id: string) => [...root, "alerts", id.toLowerCase()] as const,
  };
}

export function useIncidentListQuery(filters: Filters, page: number, paused = false) {
  const { scope, enabled } = useMonitoringScope();
  return useQuery({ ...alertPolling(scope), queryKey: incidentKeys(scope).list(filters, page),
    enabled: enabled && !paused && !filterError(filters),
    queryFn: ({ signal }) => listIncidents(scope, filters, page, signal) });
}

export function useIncidents(filters: Filters, page: number) {
  const [search, setSearch] = useState(filters.search);
  useEffect(() => {
    const timer = setTimeout(() => setSearch(filters.search), 300);
    return () => clearTimeout(timer);
  }, [filters.search]);
  const invalid = filterError(filters);
  const params = { ...filters, search };
  const query = useIncidentListQuery(params, page, search !== filters.search);
  if (invalid) return { status: "error" as const, message: "Correct the filters to load incidents." };
  if (search !== filters.search) return { status: "loading" as const };
  return queryView(query, "incident");
}

export function useIncidentDetail(id: string) {
  const { scope, enabled } = useMonitoringScope();
  return queryView(useQuery({ ...alertPolling(scope), queryKey: incidentKeys(scope).detail(id), enabled,
    queryFn: ({ signal }) => getIncident(scope, id, signal) }), "incident");
}

export function useTimeline(id: string, page: number) {
  const { scope, enabled } = useMonitoringScope();
  return queryView(useQuery({ ...alertPolling(scope), queryKey: [...incidentKeys(scope).timeline(id), page], enabled,
    queryFn: ({ signal }) => timeline(scope, id, page, signal) }), "timeline");
}

export function useAssociations(id: string, page: number) {
  const { scope, enabled } = useMonitoringScope();
  return queryView(useQuery({ ...alertPolling(scope), queryKey: [...incidentKeys(scope).alerts(id), page], enabled,
    queryFn: ({ signal }) => associations(scope, id, page, signal) }), "alert association");
}

export function incidentOptions(scope: MonitoringScope, client: QueryClient) {
  const keys = incidentKeys(scope);
  return mutationOptions({
    retry: false,
    async mutationFn(op: Operation) {
      const affected = op.kind === "create" ? [keys.lists] : [
        keys.detail(op.target.id), keys.timeline(op.target.id),
        ...(op.kind === "link" ? [keys.alerts(op.target.id)] : op.kind === "note" ? [] : [keys.lists]),
      ];
      try {
        const result = await writeIncident(scope, op);
        assertApiScope(scope.auth);
        if (result.incident) {
          const key = keys.detail(result.incident.id);
          await client.cancelQueries({ queryKey: key });
          assertApiScope(scope.auth);
          client.setQueryData(key, result.incident);
        }
        await invalidate(client, scope, affected);
        return result;
      } catch (error) {
        assertApiScope(scope.auth);
        if (error instanceof SessionScopeError) throw error;
        const problem = toApiError(error);
        if (op.kind === "create" && (!problem.status || problem.status === 408 || problem.status >= 500)) {
          await invalidate(client, scope, affected);
          throw new ApiError("Creation may have completed. Check the incident list before trying again.");
        }
        if (problem.status === 409) {
          await invalidate(client, scope, affected);
          throw new ApiError(op.kind === "link"
            ? "The incident changed or the alert belongs to another incident."
            : "The incident changed. Check its latest status before trying again.", 409);
        }
        if (problem.status === 403) throw new ApiError("You don’t have permission for this action.", 403);
        if (problem.status === 404) throw new ApiError("This resource is unavailable in this workspace.", 404);
        throw problem;
      }
    },
  });
}

type Actions = { submit: (operation: Operation) => Promise<void>; busy: boolean };
export const ActionContext = createContext<Actions | null>(null);
export const useActions = () => useContext(ActionContext);

export function useIncidentActions(): Actions {
  const { scope, enabled } = useMonitoringScope();
  const { slug } = useWorkspace();
  const router = useRouter();
  const mutation = useMutation(incidentOptions(scope, useQueryClient()));
  const lock = useRef(false);
  async function submit(operation: Operation) {
    if (!enabled || lock.current) throw new ApiError("This action is unavailable.");
    lock.current = true;
    try {
      const result = await mutation.mutateAsync(operation);
      assertApiScope(scope.auth);
      toast.success(result.message);
      if (operation.kind === "create" && result.incident) {
        router.push(workspacePath(slug) + "/incidents/" + result.incident.id);
      }
    } catch (error) {
      if (!(error instanceof SessionScopeError) && error instanceof ApiError && error.status === 409) toast.error(error.message);
      throw error;
    } finally {
      lock.current = false;
    }
  }
  return { submit, busy: !enabled || mutation.isPending };
}
