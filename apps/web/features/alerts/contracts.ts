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

type Resolution = "SERVICE_RECOVERED" | "MONITORING_PAUSED" | "MONITORING_RECONFIGURED"
  | "SERVICE_DEACTIVATED" | "STATE_RECONCILED" | "EXTERNAL_RESOLVED" | "INTEGRATION_DISABLED";
type Opening = { eventType: keyof typeof evidenceLabels; observedAt: string };
export type Occurrence = Opening & { id: string; httpStatusCode: number | null; errorType: string | null };
export type Alert = {
  id: string;
  serviceId: string;
  serviceName: string;
  source: keyof typeof sources;
  alertType: keyof typeof alertTypes;
  title: string;
  description: string | null;
  severity: keyof typeof severities;
  status: keyof typeof conditions;
  occurrenceCount: number;
  firstSeenAt: string;
  lastSeenAt: string;
  createdAt: string;
  updatedAt: string;
  resolvedAt: string | null;
  resolutionReason: Resolution | null;
  acknowledged: boolean;
  acknowledgedAt: string | null;
  acknowledgedBy: string | null;
};
export type AlertDetail = Alert & { opening: Opening | null };
export type AlertFilters = {
  status: Alert["status"] | "";
  severity: Alert["severity"] | "";
  source: Alert["source"] | "";
  acknowledged: "true" | "false" | "";
  serviceId: string;
  from: string;
  to: string;
};
