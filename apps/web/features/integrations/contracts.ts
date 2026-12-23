import { z } from "zod";

export const integrationSchema = z.object({
  name: z.string().max(150, "Use at most 150 characters.")
    .refine(value => !/[\uD800-\uDFFF]/u.test(value) && !value.includes("\0"), "Enter a valid name.")
    .trim().min(1, "Enter an integration name."),
  serviceId: z.uuid("Select a registered service."),
  type: z.literal("GENERIC_WEBHOOK"),
});

export const metadataSchema = z.object({
  id: z.uuid(), serviceId: z.uuid(), name: z.string(), type: z.literal("GENERIC_WEBHOOK"),
  enabled: z.boolean(), createdAt: z.iso.datetime(), updatedAt: z.iso.datetime(), rotatedAt: z.iso.datetime().nullable(),
});
export type IntegrationInput = z.infer<typeof integrationSchema>;
export type Integration = z.infer<typeof metadataSchema>;
export type IssueOperation = { kind: "create"; values: IntegrationInput } | { kind: "rotate"; id: string };
