"use client";

import { useRef } from "react";
import { mutationOptions, useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { assertApiScope } from "@/lib/api/client";
import { ApiError, SessionScopeError, toApiError } from "@/lib/api/errors";
import type { MonitoringScope } from "@/features/monitoring/api/services";
import { invalidate, isAccessError, pollingInterval, useMonitoringScope } from "@/features/monitoring/hooks/use-monitoring";
import { changeAcknowledgement, filterError, getAlert, listAlerts, listOccurrences, type AcknowledgementTarget } from "./api";
import type { AlertFilters } from "./contracts";

export function alertKeys(scope: MonitoringScope) {
  const root = ["alerts", scope.workspaceId, scope.auth] as const;
  const lists = [...root, "lists"] as const;
  const detail = (id: string) => [...root, "detail", id.toLowerCase()] as const;
  return { root, lists, detail,
    list: (filters: AlertFilters, page: number) => [...lists, filters, page] as const,
    occurrences: (id: string, page: number) => [...root, "occurrences", id.toLowerCase(), page] as const,
  };
}

export function alertPolling(scope: MonitoringScope) {
  return { staleTime: 15_000, gcTime: 120_000, refetchIntervalInBackground: false, retry: false,
    refetchInterval: (query: { state: { error: Error | null } }) => pollingInterval(scope, 15_000, query.state.error) };
}

export function useAlerts(filters: AlertFilters, page: number) {
  const { scope, enabled } = useMonitoringScope();
  return useQuery({ ...alertPolling(scope), queryKey: alertKeys(scope).list(filters, page),
    enabled: enabled && !filterError(filters), queryFn: ({ signal }) => listAlerts(scope, filters, page, signal) });
}

export function useAlertDetail(id: string, page: number) {
  const { scope, enabled } = useMonitoringScope();
  const keys = alertKeys(scope);
  const detail = useQuery({ ...alertPolling(scope), queryKey: keys.detail(id), enabled,
    queryFn: ({ signal }) => getAlert(scope, id, signal) });
  const evidence = useQuery({ ...alertPolling(scope), queryKey: keys.occurrences(id, page),
    enabled: enabled && !!detail.data && !isAccessError(detail.error),
    queryFn: ({ signal }) => listOccurrences(scope, id, page, signal) });
  return { detail, evidence };
}

export function acknowledgementOptions(scope: MonitoringScope, client: QueryClient) {
  const keys = alertKeys(scope);
  return mutationOptions({
    retry: false,
    async mutationFn(target: AcknowledgementTarget) {
      const affected = [keys.lists, keys.detail(target.id)];
      try {
        const result = await changeAcknowledgement(scope, target);
        await client.cancelQueries({ queryKey: keys.detail(target.id) });
        assertApiScope(scope.auth);
        client.setQueryData(keys.detail(target.id), result);
        await invalidate(client, scope, affected);
        return result;
      } catch (error) {
        assertApiScope(scope.auth);
        if (error instanceof ApiError && error.status === 409) {
          await invalidate(client, scope, affected);
          throw new ApiError("This alert changed or resolved. Refreshing its acknowledgement.", 409);
        }
        throw error;
      }
    },
  });
}

export type AcknowledgementControl = { submit: (target: AcknowledgementTarget) => void; pending: boolean };

export function useAcknowledgement() {
  const { scope, enabled } = useMonitoringScope();
  const mutation = useMutation(acknowledgementOptions(scope, useQueryClient()));
  const lock = useRef(false);
  async function submit({ id, status, acknowledged }: AcknowledgementTarget) {
    if (!enabled || lock.current) return;
    lock.current = true;
    try {
      const result = await mutation.mutateAsync({ id, status, acknowledged });
      assertApiScope(scope.auth);
      toast.success(result.acknowledged ? "Alert acknowledged." : "Acknowledgement cleared.", { id: "alert-acknowledgement" });
    } catch (error) {
      if (!(error instanceof SessionScopeError)) toast.error(toApiError(error).message);
    } finally {
      lock.current = false;
    }
  }
  return { submit, pending: !enabled || mutation.isPending };
}
