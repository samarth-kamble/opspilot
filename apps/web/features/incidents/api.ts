import { z } from "zod";
import { request, slice, type MonitoringScope } from "@/features/monitoring/api/services";
import { pageParams } from "@/features/monitoring/inputs";
import { ApiError, SessionScopeError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import { associationSchema, createSchema, eventSchema, filterError, incidentSchema, noteSchema,
  patchSchema, permissions, referenceSchema, resolutionSchema, transitions,
  type Filters, type Operation } from "./contracts";

const root = "/api/v1/incidents";
const path = (id: string) => root + "/" + z.guid().parse(id).toLowerCase();

export function incidentParams(filters: Filters, page: number) {
  const error = filterError(filters);
  if (error) throw new ApiError(error, 400);
  const { status, severity, source, assignedTo, search, openedFrom, openedTo } = filters;
  return {
    ...pageParams(page), ...(status && { status }), ...(severity && { severity }), ...(source && { source }),
    ...(assignedTo && { assignedTo }), ...(search.trim() && { search: search.trim() }),
    ...(openedFrom && { openedFrom: new Date(openedFrom + ":00Z").toISOString() }),
    ...(openedTo && { openedTo: new Date(openedTo + ":00Z").toISOString() }),
  };
}

function verified(scope: MonitoringScope, data: unknown, id?: string) {
  const incident = incidentSchema.parse(data);
  if (incident.organizationId !== scope.workspaceId || (id && incident.id !== id.toLowerCase())) {
    throw new SessionScopeError();
  }
  return incident;
}

export async function listIncidents(scope: MonitoringScope, filters: Filters, page: number, signal?: AbortSignal) {
  const { data } = await request(scope, { url: root, params: incidentParams(filters, page), signal });
  const result = slice(incidentSchema).parse(data);
  if (result.items.some(item => item.organizationId !== scope.workspaceId)) throw new SessionScopeError();
  return result;
}

export async function getIncident(scope: MonitoringScope, id: string, signal?: AbortSignal) {
  return verified(scope, (await request(scope, { url: path(id), signal })).data, id);
}

function checkedPage<T extends { items: { incidentId: string }[] }>(result: T, id: string) {
  if (result.items.some(item => item.incidentId !== id.toLowerCase())) throw new SessionScopeError();
  return result;
}

export async function timeline(scope: MonitoringScope, id: string, page: number, signal?: AbortSignal) {
  const { data } = await request(scope, { url: path(id) + "/timeline", params: pageParams(page), signal });
  return checkedPage(slice(eventSchema).parse(data), id);
}

export async function associations(scope: MonitoringScope, id: string, page: number, signal?: AbortSignal) {
  const { data } = await request(scope, { url: path(id) + "/alerts", params: pageParams(page), signal });
  return checkedPage(slice(referenceSchema).parse(data), id);
}

export async function writeIncident(scope: MonitoringScope, op: Operation) {
  const role = useAuthStore.getState().organization?.role;
  if (!role || !permissions(role).write) throw new ApiError("Incident write access is required.", 403);
  if (op.kind === "create") {
    const response = await request(scope, { method: "POST", url: root, data: createSchema.parse(op.values) });
    if (response.status !== 201) throw new ApiError("Creation wasn’t confirmed.");
    return { incident: verified(scope, response.data), message: "Incident created." };
  }
  const { id, status } = op.target;
  const url = path(id);
  if (op.kind === "note") {
    const { data } = await request(scope, { url: url + "/notes", method: "POST", data: noteSchema.parse(op) });
    const event = eventSchema.parse(data);
    if (event.incidentId !== id || event.eventType !== "NOTE_ADDED") throw new ApiError("Note wasn’t confirmed.");
    return { message: "Note added." };
  }
  if (!permissions(role, status).change) throw new ApiError("This incident has resolved.", 409);
  if (op.kind === "link") {
    const response = await request(scope, { url: url + "/alerts", method: "POST", data: associationSchema.parse(op) });
    const link = referenceSchema.parse(response.data);
    if (link.incidentId !== id || link.alertId !== op.alertId.toLowerCase() || ![200, 201].includes(response.status)) {
      throw new ApiError("Association wasn’t confirmed.");
    }
    return { message: response.status === 201 ? "Alert associated." : "Alert already associated." };
  }
  if (op.kind === "status" && !transitions[status].includes(op.next)) throw new ApiError("Invalid transition.", 409);
  const action = op.kind === "assignment"
    ? { method: "PUT", url: url + "/assignment", data: { assignedTo: z.guid().nullable().parse(op.assignedTo) } }
    : op.kind === "status"
      ? { method: "PATCH", url: url + "/status", data: { status: op.next,
          ...(op.next === "RESOLVED" && resolutionSchema.parse(op.resolution)) } }
      : { method: "PATCH", url, data: patchSchema.parse(op.values) };
  const response = await request(scope, action);
  return { incident: verified(scope, response.data, id), message: "Incident updated." };
}
