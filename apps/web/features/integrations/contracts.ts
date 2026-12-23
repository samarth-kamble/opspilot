import { z } from "zod";

export const integrationSchema = z.object({
  name: z.string().max(150, "Use at most 150 characters.").trim().min(1, "Enter an integration name."),
  serviceId: z.uuid("Select a registered service."),
  type: z.literal("GENERIC_WEBHOOK"),
});

export type IntegrationInput = z.infer<typeof integrationSchema>;
export type Integration = IntegrationInput & {
  id: string;
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
  rotatedAt: string | null;
};
