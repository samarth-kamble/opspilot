"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { authScope, useAuthStore } from "@/stores/auth-store";
import { listConnections } from "../api/connections";
import { listSessions, revokeAllSessions, revokeSession } from "../api/sessions";

export const accountConnectionsKey = ["account", "connections"] as const;
const sessionsKey = ["account", "sessions"] as const;

export function useAccountConnections() {
  const scope = useAuthStore(authScope);
  return useQuery({ queryKey: [...accountConnectionsKey, scope], queryFn: ({ signal }) => listConnections(signal) });
}

export function useAccountSessions() {
  const scope = useAuthStore(authScope);
  return useQuery({ queryKey: [...sessionsKey, scope], queryFn: ({ signal }) => listSessions(signal) });
}

export function useSessionManagement() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (target: { id: string; current: boolean } | "all") =>
      target === "all" ? revokeAllSessions() : revokeSession(target.id, target.current),
    onSuccess: (_, target) => {
      if (target !== "all") toast.success("Session revoked.", { id: `session-revoked-${target.id}` });
      void client.invalidateQueries({ queryKey: sessionsKey });
    },
  });
}
