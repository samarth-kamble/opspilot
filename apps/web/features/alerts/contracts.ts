import { z } from "zod";

export const conditions = { FIRING: "Firing", RESOLVED: "Resolved" };
export const severities = { CRITICAL: "Critical", HIGH: "High", MEDIUM: "Medium", LOW: "Low", INFO: "Info" };
export const sources = { HEALTH_CHECK: "Health check", EXTERNAL_WEBHOOK: "External webhook" };
export const alertTypes = { SERVICE_UNAVAILABLE: "Service unavailable", EXTERNAL_CONDITION: "External condition" };

export const evidenceLabels = {
  SERVICE_DOWN: "Health check · Service down",
  SERVICE_RECOVERED: "Health check · Verified recovery",
  MONITORING_PAUSED: "Administrative retirement · Monitoring paused",
  MONITORING_RESUMED: "Monitoring resumed",
  MONITORING_RECONFIGURED: "Administrative retirement · Monitoring reconfigured",
  SERVICE_DEACTIVATED: "Administrative retirement · Service deactivated",
  RECONCILED_DOWN: "Reconciliation · Down state confirmed",
  STATE_RECONCILED: "Reconciliation · State corrected",
  EXTERNAL_FIRING: "Webhook delivery · Firing",
  EXTERNAL_RESOLVED: "Webhook delivery · Producer reported resolution",
  INTEGRATION_DISABLED: "Administrative retirement · Integration disabled",
  EXTERNAL_RETIRED: "Administrative retirement · External condition retired",
};

export type AlertFilters = {
  status: Alert["status"] | "";
  severity: Alert["severity"] | "";
  source: Alert["source"] | "";
  acknowledged: "true" | "false" | "";
  serviceId: string;
  from: string;
  to: string;
};

const keys = <T extends string>(labels: Record<T, string>) => z.enum(Object.keys(labels) as [T, ...T[]]);
const instant = z.iso.datetime();
const opening = z.object({ eventType: keys(evidenceLabels), observedAt: instant });
export const occurrenceSchema = opening.extend({
  id: z.uuid(), httpStatusCode: z.int().nullable(), errorType: z.string().nullable(),
});
export const alertSchema = z.object({
  id: z.uuid(), serviceId: z.uuid(), serviceName: z.string(), source: keys(sources), alertType: keys(alertTypes),
  title: z.string(), description: z.string().nullable(), severity: keys(severities), status: keys(conditions),
  occurrenceCount: z.int().nonnegative(), firstSeenAt: instant, lastSeenAt: instant, createdAt: instant, updatedAt: instant,
  resolvedAt: instant.nullable(), resolutionReason: z.enum(["SERVICE_RECOVERED", "MONITORING_PAUSED",
    "MONITORING_RECONFIGURED", "SERVICE_DEACTIVATED", "STATE_RECONCILED", "EXTERNAL_RESOLVED", "INTEGRATION_DISABLED"]).nullable(),
  acknowledged: z.boolean(), acknowledgedAt: instant.nullable(), acknowledgedBy: z.uuid().nullable(),
});
export const detailSchema = alertSchema.extend({ opening: opening.nullable() });
export type Alert = z.infer<typeof alertSchema>;
export type AlertDetail = z.infer<typeof detailSchema>;
export type Occurrence = z.infer<typeof occurrenceSchema>;
