import { z } from "zod";
import { api } from "@/lib/api/client";
import { ApiError } from "@/lib/api/errors";
import { membershipRoleSchema } from "@/features/organizations/types/contracts";

const acceptanceSchema = z.object({
  organizationId: z.uuid(),
  membershipId: z.uuid(),
  role: membershipRoleSchema,
});

export async function acceptInvitation(token: string) {
  const { data } = await api.post("/api/v1/invitations/accept", { token });
  const result = acceptanceSchema.safeParse(data);
  if (!result.success) throw new ApiError("Couldn’t confirm the invitation response. Check your workspace list.", 502);
  return result.data;
}

export async function rejectInvitation(token: string) {
  await api.post("/api/v1/invitations/reject", { token });
}
