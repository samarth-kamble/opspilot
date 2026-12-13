import { z } from "zod";

export const membershipRoleSchema = z.enum(["OWNER", "ADMIN", "ENGINEER", "VIEWER"]);

export const organizationSchema = z.object({
  id: z.uuid(),
  name: z.string(),
  slug: z.string(),
  logo: z.string().nullable(),
  role: membershipRoleSchema,
});

export const organizationsSchema = z.array(organizationSchema);
export type Organization = z.infer<typeof organizationSchema>;
export type CreateOrganizationRequest = { name: string; slug: string };

export const memberSchema = z.object({
  id: z.uuid(), userId: z.uuid(), name: z.string(), email: z.email(),
  role: membershipRoleSchema, active: z.boolean(),
});
export type Member = z.infer<typeof memberSchema>;
export const invitationRoleSchema = membershipRoleSchema.exclude(["OWNER"]);
export const invitationSchema = z.object({
  id: z.uuid(), email: z.email(), role: invitationRoleSchema,
  status: z.enum(["PENDING", "ACCEPTED", "REJECTED", "REVOKED", "EXPIRED"]),
  expiresAt: z.iso.datetime({ offset: true }),
});
export type Invitation = z.infer<typeof invitationSchema>;
export const invitationPageSchema = z.object({
  items: z.array(invitationSchema), page: z.number().int().min(0).max(1_000_000),
  size: z.number().int().min(1).max(100), hasNext: z.boolean(),
});
