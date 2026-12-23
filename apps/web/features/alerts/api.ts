import { z } from "zod";
import { request, slice, type MonitoringScope } from "@/features/monitoring/api/services";
import { pageParams } from "@/features/monitoring/inputs";
import { ApiError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import { alertSchema, detailSchema, occurrenceSchema, type Alert, type AlertFilters } from "./contracts";

const root = "/api/v1/alerts";
const path = (id: string) => root + "/" + z.uuid().parse(id).toLowerCase();


function utc(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(value) || value < "1970-01-01T00:00") return;
  const date = new Date(value + ":00Z");
  if (Number.isFinite(date.getTime()) && date.toISOString().slice(0, 16) === value) return date.toISOString();
}

export function filterError({ from, to }: AlertFilters) {
  if ((from && !utc(from)) || (to && !utc(to))) return "Choose valid UTC dates between 1970 and 9999.";
  return from && to && from >= to ? "Choose an end time after the start time." : "";
}

export function alertParams(filters: AlertFilters, page: number) {
  const { status, severity, serviceId, source, acknowledged, from, to } = filters;
  const error = filterError(filters);
  if (error) throw new ApiError(error, 400);
  return {
    ...pageParams(page), ...(status && { status }), ...(severity && { severity }),
    ...(serviceId && { serviceId: z.uuid().parse(serviceId) }), ...(source && { source }),
    ...(acknowledged && { acknowledged: acknowledged === "true" }),
    ...(from && { from: utc(from) }), ...(to && { to: utc(to) }),
  };
}

export async function listAlerts(scope: MonitoringScope, filters: AlertFilters, page: number, signal?: AbortSignal) {
  const { data } = await request(scope, { url: root, params: alertParams(filters, page), signal });
  return slice(alertSchema).parse(data);
}

function detail(data: unknown, id: string) {
  const result = detailSchema.parse(data);
  if (result.id !== id.toLowerCase()) throw new ApiError("Couldn’t verify the alert.");
  return result;
}

export async function getAlert(scope: MonitoringScope, id: string, signal?: AbortSignal) {
  return detail((await request(scope, { url: path(id), signal })).data, id);
}

export async function listOccurrences(scope: MonitoringScope, id: string, page: number, signal?: AbortSignal) {
  const { data } = await request(scope, { url: path(id) + "/occurrences", params: pageParams(page), signal });
  return slice(occurrenceSchema).parse(data);
}

export type AcknowledgementTarget = Pick<Alert, "id" | "acknowledged" | "status">;

export async function changeAcknowledgement(scope: MonitoringScope, alert: AcknowledgementTarget) {
  const role = useAuthStore.getState().organization?.role;
  if (!role || role === "VIEWER") throw new ApiError("Acknowledgement requires write access.", 403);
  if (alert.status !== "FIRING") throw new ApiError("This alert has resolved.", 409);
  const action = alert.acknowledged ? "unacknowledge" : "acknowledge";
  const response = await request(scope, { url: path(alert.id) + "/" + action, method: "POST" });
  const confirmed = detail(response.data, alert.id);
  if (confirmed.acknowledged === alert.acknowledged) throw new ApiError("Acknowledgement wasn’t confirmed.", 409);
  return confirmed;
}
