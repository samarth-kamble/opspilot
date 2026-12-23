"use client";

import { useLayoutEffect, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { alertKeys } from "@/features/alerts/hooks";
import type { MonitoringScope } from "@/features/monitoring/api/services";
import { invalidate, useMonitoringScope } from "@/features/monitoring/hooks/use-monitoring";
import { assertApiScope } from "@/lib/api/client";
import { ApiError, SessionScopeError, toApiError } from "@/lib/api/errors";
import { disableIntegration, getIntegration, issueCredential, listIntegrations } from "./api";
import type { IssueOperation } from "./contracts";

export function integrationKeys(scope: MonitoringScope) {
  const root = ["alert-integrations", scope.workspaceId, scope.auth] as const;
  return { root, list: (page: number) => [...root, "list", page] as const,
    detail: (id: string) => [...root, "detail", id.toLowerCase()] as const };
}

export function useIntegrations(page: number) {
  const { scope, enabled } = useMonitoringScope();
  return useQuery({ queryKey: integrationKeys(scope).list(page), enabled, retry: false,
    queryFn: ({ signal }) => listIntegrations(scope, page, signal) });
}

export function useIntegration(id: string) {
  const { scope, enabled } = useMonitoringScope();
  return useQuery({ queryKey: integrationKeys(scope).detail(id), enabled, retry: false,
    queryFn: ({ signal }) => getIntegration(scope, id, signal) });
}

export async function issueOnce(client: QueryClient, scope: MonitoringScope, operation: IssueOperation,
  signal: AbortSignal, disclose: (token: string) => void) {
  const keys = integrationKeys(scope);
  try {
    const { integration, token } = await issueCredential(scope, operation, signal);
    assertApiScope(scope.auth);
    if (signal.aborted) throw new SessionScopeError();
    client.setQueryData(keys.detail(integration.id), integration);
    disclose(token);
  } catch (error) {
    assertApiScope(scope.auth);
    if (signal.aborted || error instanceof SessionScopeError) throw new SessionScopeError();
    const problem = toApiError(error);
    if (!problem.status || problem.status === 408 || problem.status >= 500) {
      throw new ApiError("The change may have completed. Check the integration list before trying again. A lost token can’t be recovered. Rotate it to issue a new one.");
    }
    throw problem;
  } finally {
    if (!signal.aborted) await invalidate(client, scope, [keys.root]);
  }
}

export function useIntegrationActions() {
  const client = useQueryClient();
  const { scope, enabled } = useMonitoringScope();
  const [credential, setCredential] = useState<string | null>(null);
  const active = useRef<AbortController | null>(null);
  useLayoutEffect(() => () => {
    active.current?.abort();
    // Next can retain hidden route state across navigation.
    setCredential(null);
  }, []);

  const disable = useMutation({
    retry: false,
    mutationFn: async (id: string) => {
      await disableIntegration(scope, id);
      await invalidate(client, scope, [integrationKeys(scope).root, alertKeys(scope).root]);
      assertApiScope(scope.auth);
      toast.success("Integration disabled.", { id: "integration-disabled" });
    },
  });

  async function issue(operation: IssueOperation) {
    if (!enabled || active.current || credential) throw new ApiError("Close the current operation first.");
    const controller = new AbortController();
    active.current = controller;
    try {
      await issueOnce(client, scope, operation, controller.signal, setCredential);
    } finally {
      active.current = null;
    }
  }
  return { issue, disable: disable.mutateAsync, credential, dismiss: () => setCredential(null) };
}
