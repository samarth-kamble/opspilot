"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { authScope, useAuthStore } from "@/stores/auth-store";
import { activateOrganization, createOrganization, listOrganizations } from "../api/organizations";

export const organizationKeys = {
  lists: ["organizations", "list"] as const,
  list: (scope: string) => ["organizations", "list", scope] as const,
};

export function useOrganizations() {
  const authenticated = useAuthStore((state) => state.status === "authenticated");
  const scope = useAuthStore(authScope);
  return useQuery({
    queryKey: organizationKeys.list(scope),
    queryFn: ({ signal }) => listOrganizations(signal),
    enabled: authenticated,
    staleTime: 30_000,
  });
}

export function useCreateOrganization() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: createOrganization,
    onSuccess: () => { void client.invalidateQueries({ queryKey: organizationKeys.lists }); },
  });
}

export function useActivateOrganization() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: async (id: string) => {
      await client.cancelQueries();
      await activateOrganization(id);
    },
  });
}
