"use client";

import { mutationOptions, useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { getSessionManager } from "@/lib/auth/session";
import { authScope, useAuthStore } from "@/stores/auth-store";
import * as management from "../api/management";
import { useWorkspace } from "../workspace-context";
import { organizationKeys } from "./use-organizations";
import type { Member, Organization } from "../types/contracts";
import type { EditableRole } from "../components/settings/permissions";

function useScope() {
  const { id } = useWorkspace();
  const scope = useAuthStore(authScope);
  return { id, key: ["workspace-management", scope, id] as const };
}

export function useWorkspaceDetails() {
  const { id, key } = useScope();
  return useQuery({ queryKey: [...key, "general"], queryFn: ({ signal }) => management.getWorkspace(id, signal) });
}

export function useWorkspaceMembers(enabled = true) {
  const { id, key } = useScope();
  return useQuery({ queryKey: [...key, "members"], queryFn: ({ signal }) => management.listMembers(id, signal), enabled });
}

export function useWorkspaceInvitations(page: number, enabled: boolean) {
  const { id, key } = useScope();
  return useQuery({ queryKey: [...key, "invitations", page], queryFn: ({ signal }) => management.listInvitations(id, page, signal), enabled });
}

type Operation =
  | { type: "update"; values: { name: string; slug: string; logo?: string } }
  | { type: "deactivate" }
  | { type: "transfer" | "remove"; member: Member }
  | { type: "role"; member: Member; role: EditableRole }
  | { type: "invite"; email: string; role: EditableRole }
  | { type: "resend" | "revoke"; invitationId: string };

const messages = {
  update: "Changes saved.", transfer: "Ownership transferred.", remove: "Member removed.",
  role: "Role updated.", invite: "Invitation sent.", resend: "Invitation sent.", revoke: "Invitation revoked.",
};

export function useWorkspaceManagement() {
  const { id, key } = useScope();
  const client = useQueryClient();
  return useMutation(workspaceManagementOptions(id, key, client));
}

export function workspaceManagementOptions(id: string, key: readonly string[], client: QueryClient) {
  return mutationOptions({
    retry: false,
    async mutationFn(operation: Operation): Promise<Organization | undefined> {
      const state = useAuthStore.getState();
      const affectsSession = operation.type === "deactivate" || operation.type === "transfer" ||
        ((operation.type === "role" || operation.type === "remove") && operation.member.userId === state.user?.id);
      let updated: Organization | undefined;
      switch (operation.type) {
        case "update": updated = await management.updateWorkspace(id, operation.values); break;
        case "deactivate": await management.deactivateWorkspace(id); break;
        case "transfer": await management.transferOwnership(id, operation.member.id); break;
        case "remove": await management.removeMember(id, operation.member.id); break;
        case "role": await management.updateMemberRole(id, operation.member.id, operation.role); break;
        case "invite": await management.sendInvitation(id, { email: operation.email, role: operation.role }); break;
        case "resend": await management.resendInvitation(id, operation.invitationId); break;
        case "revoke": await management.revokeInvitation(id, operation.invitationId); break;
      }
      if (updated) {
        const listKey = organizationKeys.list(authScope(state));
        await client.cancelQueries({ queryKey: listKey, exact: true });
        if (authScope(useAuthStore.getState()) === authScope(state)) {
          client.setQueryData<Organization[]>(listKey, (list) =>
            list?.map((item) => item.id === updated.id ? updated : item));
        }
      }
      const current = useAuthStore.getState();
      if (affectsSession && current.accessToken && current.user?.id === state.user?.id && current.organization?.id === id) {
        // Identity changed the old token's role or membership. Reconcile once under the shared refresh lock.
        await getSessionManager().refresh(current.accessToken).catch(() => {});
      }
      return updated;
    },
    onSuccess: (_, { type }) => {
      if (type !== "deactivate") toast.success(messages[type], { id: `workspace-${id}-${type}` });
      void client.invalidateQueries({ queryKey: key });
      void client.invalidateQueries({ queryKey: organizationKeys.lists });
    },
  });
}
