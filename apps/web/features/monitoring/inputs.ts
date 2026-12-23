import { z } from "zod";
import type { ServiceUpdate } from "./api/services";
import type { ServiceDetailsInput } from "./schemas/service";
import type { HistoryDates, HistoryParams, ServiceFilters, ServiceListParams } from "./types/contracts";

export const monitoringPageSize = 20;
export const maxPage = 1000;

export function pageParams(page: number) {
  return { page: z.int().min(0).max(maxPage).parse(page), size: monitoringPageSize };
}

export function serviceParams(filters: ServiceFilters, page: number): ServiceListParams {
  return { page, size: monitoringPageSize, search: filters.search.trim() || undefined,
    environment: filters.environment || undefined, serviceType: filters.serviceType || undefined,
    status: filters.status || undefined };
}

export function historyParams(dates: HistoryDates, page: number): HistoryParams {
  return { page, size: monitoringPageSize, from: dates.from ? dates.from + "T00:00:00.000Z" : undefined,
    to: dates.to ? dates.to + "T23:59:59.999Z" : undefined };
}

export function historyDateError(dates: HistoryDates, now = Date.now()) {
  const dayMs = 86_400_000;
  if ([dates.from, dates.to].some((value) => value && (!/^\d{4}-\d{2}-\d{2}$/.test(value) ||
      value < "1970-01-01" || value > "9999-12-31" || !Number.isFinite(Date.parse(value))))) {
    return "Choose dates between 1970 and 9999.";
  }
  const end = dates.to ? Date.parse(dates.to) + dayMs - 1 : now;
  const start = dates.from ? Date.parse(dates.from) : end - 30 * dayMs;
  return start > end || end - start > 90 * dayMs ? "Choose an ordered date range of 90 days or fewer." : "";
}

export function servicePatch(values: ServiceDetailsInput, dirty: Partial<Record<keyof ServiceDetailsInput, boolean>>): ServiceUpdate {
  return {
    ...(dirty.name && { name: values.name }),
    ...(dirty.slug && { slug: values.slug }),
    ...(dirty.description && { description: values.description || null }),
    ...(dirty.environment && { environment: values.environment }),
    ...(dirty.serviceType && { serviceType: values.serviceType }),
    ...(dirty.baseUrl && { baseUrl: values.baseUrl || null }),
  };
}
