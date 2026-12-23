import { z } from "zod";
import { monitoringPermissions } from "@/features/monitoring/presentation";
import type { Member, Organization } from "@/features/organizations/types/contracts";
import { isResourceId } from "@/features/organizations/workspace-route";

export type Role = Organization["role"];
export const statuses = {
  OPEN: "Open", INVESTIGATING: "Investigating", MITIGATED: "Mitigated", RESOLVED: "Resolved",
};
export const sources = { MANUAL: "Manual", ALERT_CORRELATION: "Alert correlation" };
export const severity = z.enum(["CRITICAL", "HIGH", "MEDIUM", "LOW"], { error: "Select a severity." });
export type Status = keyof typeof statuses;
export const transitions: Record<Status, readonly Status[]> = {
  OPEN: ["INVESTIGATING", "MITIGATED", "RESOLVED"],
  INVESTIGATING: ["MITIGATED", "RESOLVED"],
  MITIGATED: ["RESOLVED"],
  RESOLVED: [],
};

export type Incident = {
  id: string;
  organizationId: string;
  title: string;
  description: string | null;
  severity: z.infer<typeof severity>;
  status: Status;
  source: keyof typeof sources;
  assignedTo: string | null;
  createdBy: string | null;
  openedAt: string;
  investigatingAt: string | null;
  mitigatedAt: string | null;
  resolvedAt: string | null;
  resolutionSummary: string | null;
  rootCause: string | null;
  createdAt: string;
  updatedAt: string;
  version: number;
};

export const events = {
  INCIDENT_CREATED: "Incident created", INCIDENT_UPDATED: "Incident updated",
  STATUS_CHANGED: "Status changed", SEVERITY_CHANGED: "Severity changed",
  ASSIGNED: "Assigned", UNASSIGNED: "Unassigned", ALERT_LINKED: "Alert linked",
  NOTE_ADDED: "Investigation note", INCIDENT_RESOLVED: "Incident resolved",
};
export type TimelineEvent = {
  id: string; incidentId: string; eventType: keyof typeof events; actorType: "USER" | "SYSTEM";
  actorId: string | null; message: string; occurredAt: string; createdAt: string;
};
export type AlertReference = {
  id: string; incidentId: string; alertId: string; serviceId: string; linkedAt: string; linkedBy: string | null;
};

export function permissions(role: Role, status?: Status) {
  const write = monitoringPermissions(role).manage;
  return { write, change: write && !!status && status !== "RESOLVED", note: write && !!status };
}

export function eligible(member: Member) {
  return member.active && permissions(member.role).write;
}

const requiredText = (max: number) => z.string().max(max).refine(value => !!value.trim(), "Required.");
const optionalText = z.string().max(4000).optional();
export const createSchema = z.object({ title: requiredText(200), description: optionalText, severity });
export const editSchema = createSchema.extend({ rootCause: optionalText });
export const resolutionSchema = z.object({ resolutionSummary: requiredText(4000), rootCause: optionalText });
export const noteSchema = z.object({ message: requiredText(2000) });
export const associationSchema = z.object({ alertId: z.string().refine(isResourceId, "Enter a valid alert ID.") });

export type Filters = {
  status: Status | ""; severity: Incident["severity"] | ""; source: Incident["source"] | "";
  assignedTo: string; search: string; openedFrom: string; openedTo: string;
};
export const emptyFilters: Filters = {
  status: "", severity: "", source: "", assignedTo: "", search: "", openedFrom: "", openedTo: "",
};
export function filterError({ assignedTo, openedFrom, openedTo, search }: Filters) {
  if (assignedTo && !isResourceId(assignedTo)) return "Enter a valid assigned user ID.";
  if (search.length > 200) return "Search must be 200 characters or fewer.";
  if (openedFrom && openedTo && openedFrom >= openedTo) return "The end must be after the start.";
}

export function listState(current: { filters: Filters; page: number }, change: Partial<Filters> | number) {
  if (typeof change === "number") return { ...current, page: Math.max(0, Math.min(1000, change)) };
  return { filters: { ...current.filters, ...change }, page: 0 };
}
