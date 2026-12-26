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

const id = z.string().refine(isResourceId);
const time = z.iso.datetime();
export const incidentSchema = z.object({
  id, organizationId: id, title: z.string(), description: z.string().nullable(), severity,
  status: z.enum(Object.keys(statuses) as Status[]),
  source: z.enum(Object.keys(sources) as (keyof typeof sources)[]),
  assignedTo: id.nullable(), createdBy: id.nullable(), openedAt: time,
  investigatingAt: time.nullable(), mitigatedAt: time.nullable(), resolvedAt: time.nullable(),
  resolutionSummary: z.string().nullable(), rootCause: z.string().nullable(),
  createdAt: time, updatedAt: time, version: z.int().nonnegative(),
});
export type Incident = z.infer<typeof incidentSchema>;

export const events = {
  INCIDENT_CREATED: "Incident created", INCIDENT_UPDATED: "Incident updated",
  STATUS_CHANGED: "Status changed", SEVERITY_CHANGED: "Severity changed",
  ASSIGNED: "Assigned", UNASSIGNED: "Unassigned", ALERT_LINKED: "Alert linked",
  NOTE_ADDED: "Investigation note", INCIDENT_RESOLVED: "Incident resolved",
  ALERT_RESOLUTION_RECORDED: "Alert resolution recorded",
};
export const eventSchema = z.object({
  id, incidentId: id, eventType: z.enum(Object.keys(events) as (keyof typeof events)[]),
  actorType: z.enum(["USER", "SYSTEM"]), actorId: id.nullable(), message: z.string(),
  occurredAt: time, createdAt: time,
});
export type TimelineEvent = z.infer<typeof eventSchema>;
export const referenceSchema = z.object({
  id, incidentId: id, alertId: id, serviceId: id, linkedAt: time, linkedBy: id.nullable(),
});
export type AlertReference = z.infer<typeof referenceSchema>;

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
export const associationSchema = z.object({ alertId: z.string().refine(isResourceId, "Select an alert.") });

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
  for (const value of [openedFrom, openedTo]) {
    if (!value) continue;
    const date = new Date(value + ":00Z");
    if (!Number.isFinite(date.getTime()) || date.toISOString().slice(0, 16) !== value) return "Enter valid UTC dates.";
  }
  if (openedFrom && openedTo && openedFrom >= openedTo) return "The end must be after the start.";
}

export function listState(current: { filters: Filters; page: number }, change: Partial<Filters> | number) {
  if (typeof change === "number") return { ...current, page: Math.max(0, Math.min(1000, change)) };
  return { filters: { ...current.filters, ...change }, page: 0 };
}

export type Metadata = z.infer<typeof editSchema>;
export const patchSchema = editSchema.partial().extend({
  description: optionalText.nullable(), rootCause: optionalText.nullable(),
});

export function metadataPatch(values: Metadata, dirty: Partial<Record<keyof Metadata, boolean>>) {
  return {
    ...(dirty.title && { title: values.title }),
    ...(dirty.severity && { severity: values.severity }),
    ...(dirty.description && { description: values.description || null }),
    ...(dirty.rootCause && { rootCause: values.rootCause || null }),
  };
}

type Target = Pick<Incident, "id" | "status">;
export type Operation =
  | { kind: "create"; values: z.infer<typeof createSchema> }
  | { kind: "edit"; target: Target; values: z.infer<typeof patchSchema> }
  | { kind: "status"; target: Target; next: Status; resolution?: z.infer<typeof resolutionSchema> }
  | { kind: "assignment"; target: Target; assignedTo: string | null }
  | { kind: "note"; target: Target; message: string }
  | { kind: "link"; target: Target; alertId: string };
