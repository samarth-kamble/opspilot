"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { acceptInvitation, rejectInvitation } from "../api/invitations";
import { organizationKeys } from "@/features/organizations/hooks/use-organizations";
import { ApiError } from "@/lib/api/errors";
import { getPendingInvitation } from "@/lib/auth/pending-invitation";
import { useAuthStore } from "@/stores/auth-store";

export function useInvitationResponse() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: async (action: "accept" | "reject") => {
      const state = useAuthStore.getState();
      if (state.status !== "authenticated" || !state.user?.emailVerified) {
        throw new ApiError("Verify your email before responding.", 403);
      }
      // The invitation credential never enters the mutation cache.
      const token = getPendingInvitation();
      if (!token) throw new ApiError("This invitation can’t be used.", 400);
      if (action === "accept") await acceptInvitation(token);
      else await rejectInvitation(token);
    },
    onSuccess: (_data, action) => {
      if (action === "accept") void client.invalidateQueries({ queryKey: organizationKeys.lists });
    },
  });
}
