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
