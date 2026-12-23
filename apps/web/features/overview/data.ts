import type { UseQueryResult } from "@tanstack/react-query";
import type { SettingsData } from "@/components/layouts/settings/settings-controls";
import type { AlertFilters } from "@/features/alerts/contracts";
import { emptyFilters, type Incident } from "@/features/incidents/contracts";
import { queryView } from "@/features/monitoring/hooks/use-monitoring";
import { serviceParams } from "@/features/monitoring/inputs";
import type { PageSlice, Service } from "@/features/monitoring/types/contracts";
import { ApiError } from "@/lib/api/errors";

export const attention: AlertFilters = {
  status: "FIRING", acknowledged: "false", severity: "", serviceId: "", source: "", from: "", to: "",
};

const services = serviceParams({ environment: "", serviceType: "", status: "", search: "" }, 0);
export const overviewFilters = {
  services, down: { ...services, status: "DOWN" }, degraded: { ...services, status: "DEGRADED" },
  open: { ...emptyFilters, status: "OPEN" }, investigating: { ...emptyFilters, status: "INVESTIGATING" },
  mitigated: { ...emptyFilters, status: "MITIGATED" }, recent: emptyFilters,
} as const;

export type Feed<T> = SettingsData<readonly T[]> & { warning?: string };
export type HealthIssue = Service & { status: "DOWN" | "DEGRADED" };

export function feed<T>(query: UseQueryResult<PageSlice<T>>, label: string): Feed<T> {
  const state = queryView(query, label);
  if (state.status === "ready") {
    return { status: "ready", data: state.data.items,
      warning: query.isRefetchError ? "Refresh failed. Showing the last confirmed results." : undefined };
  }
  if (query.error instanceof ApiError && query.error.status === 503) return { status: "unavailable" };
  return state;
}

// A status can change between independent reads. Never count or display the same ID twice.
function combine<T extends { id: string }>(parts: Feed<T>[], compare: (a: T, b: T) => number): Feed<T> {
  const rows = parts.flatMap(part => part.status === "ready" ? part.data : []).sort(compare);
  const missing = parts.find(part => part.status === "error") ?? parts.find(part => part.status !== "ready");
  if (!rows.length && missing) return missing;
  const unique = new Map<string, T>();
  for (const row of rows) if (!unique.has(row.id)) unique.set(row.id, row);
  return { status: "ready", data: [...unique.values()],
    warning: missing ? (missing.status === "loading" ? "Loading remaining results…" : "Some results are unavailable.")
      : parts.find(part => part.warning)?.warning };
}

export function activeIncidents(parts: Feed<Incident>[]) {
  return combine(parts, (a, b) => Date.parse(b.openedAt) - Date.parse(a.openedAt) ||
    b.id.localeCompare(a.id) || b.version - a.version);
}

export function healthIssues(down: Feed<Service>, degraded: Feed<Service>) {
  function tagged(feed: Feed<Service>, status: HealthIssue["status"]): Feed<HealthIssue> {
    return feed.status === "ready" ? { ...feed, data: feed.data.map(service => ({ ...service, status })) } : feed;
  }
  return combine([tagged(down, "DOWN"), tagged(degraded, "DEGRADED")],
    (a, b) => a.status === b.status ? a.name.localeCompare(b.name) : a.status === "DOWN" ? -1 : 1);
}
