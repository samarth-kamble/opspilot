import { z } from "zod";
import { checkMethods, environments, serviceTypes } from "../types/contracts";

function isEndpoint(value: string) {
  const authority = /^https?:\/\/([^/?#]+)(?![\\])(?=[/?#]|$)/i.exec(value)?.[1];
  if (!authority || /[\\#]|[^\x21-\x7e]/.test(value)) return false;

  const [, name, port] = /^([a-z0-9.-]+)(?::([1-9][0-9]{0,4}))?$/i.exec(authority) ?? [];
  if (!name || name.length > 253 || (port && Number(port) > 65535)) return false;
  const host = name.toLowerCase();
  const dnsName = /^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+(?:[a-z]{2,63}|xn--[a-z0-9-]{1,59})$/;
  return dnsName.test(host) && !host.endsWith(".local") && !host.endsWith(".localhost") &&
    host !== "metadata.google.internal" && !value.slice(value.indexOf("://") + 3 + authority.length).startsWith("//");
}

// Syntax only. The backend validates resolved addresses when it executes a check.
const endpointUrl = z.string().trim().max(2048, "Use 2,048 characters or fewer.")
  .refine(isEndpoint, "Enter an HTTP or HTTPS URL with a DNS hostname and no credentials or fragment.");

export const serviceDetailsSchema = z.object({
  name: z.string().trim().min(1, "Enter a service name.").max(150, "Use 150 characters or fewer."),
  slug: z.string().trim().toLowerCase().min(1, "Enter a slug.")
    .max(100, "Use 100 characters or fewer.")
    .regex(/^[a-z0-9]+(?:-[a-z0-9]+)*$/, "Use letters and numbers separated by single hyphens."),
  description: z.string().max(4000, "Use 4,000 characters or fewer."),
  environment: z.enum(environments, { error: "Choose an environment." }),
  serviceType: z.enum(serviceTypes, { error: "Choose a service type." }),
  baseUrl: z.union([z.literal(""), endpointUrl]),
});

function integer(min: number, max: number) {
  return z.number({ error: "Enter a number." }).int("Enter a whole number.")
    .min(min, `Enter at least ${min.toLocaleString("en-US")}.`)
    .max(max, `Enter at most ${max.toLocaleString("en-US")}.`);
}

export const healthConfigurationSchema = z.object({
  endpointUrl,
  method: z.enum(checkMethods, { error: "Choose GET or HEAD." }),
  expectedStatusMin: integer(100, 599),
  expectedStatusMax: integer(100, 599),
  intervalSeconds: integer(10, 3600),
  timeoutMs: integer(100, 30000),
  failureThreshold: integer(1, 10),
  recoveryThreshold: integer(1, 10),
}).superRefine((values, ctx) => {
  if (values.expectedStatusMax < values.expectedStatusMin) {
    ctx.addIssue({ code: "custom", path: ["expectedStatusMax"], message: "Enter a maximum at or above the minimum." });
  }
  if (values.timeoutMs >= values.intervalSeconds * 1000) {
    ctx.addIssue({ code: "custom", path: ["timeoutMs"], message: "The timeout must be shorter than the interval." });
  }
});

export type ServiceDetailsInput = z.infer<typeof serviceDetailsSchema>;
export type HealthConfigurationInput = z.infer<typeof healthConfigurationSchema>;

export const healthDefaults: HealthConfigurationInput = {
  endpointUrl: "", method: "GET", expectedStatusMin: 200, expectedStatusMax: 299,
  intervalSeconds: 30, timeoutMs: 5000, failureThreshold: 3, recoveryThreshold: 2,
};
