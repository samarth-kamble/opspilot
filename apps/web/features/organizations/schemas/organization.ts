import { z } from "zod";

const slugMaxLength = 100;

export const createOrganizationSchema = z.object({
  name: z.string().trim().min(1, "Enter a workspace name.").max(150, "Use 150 characters or fewer."),
  slug: z.string().trim().toLowerCase()
    .min(1, "Enter a workspace slug.")
    .max(slugMaxLength, "Use 100 characters or fewer.")
    .regex(/^[a-z0-9]+(?:-[a-z0-9]+)*$/, "Use letters and numbers separated by single hyphens."),
});

export function slugFromName(name: string) {
  return name.normalize("NFKD").replace(/\p{M}/gu, "").toLowerCase()
    .replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "")
    .slice(0, slugMaxLength).replace(/-+$/, "");
}
