import type { Organization } from "@/features/organizations/types/contracts";
import type { CheckError, Environment, HealthStatus, ObservationOutcome, ServiceType } from "./types/contracts";

export const environmentLabels: Record<Environment, string> = {
  PRODUCTION: "Production", STAGING: "Staging", DEVELOPMENT: "Development", TEST: "Test",
};

export const serviceTypeLabels: Record<ServiceType, string> = {
  HTTP_API: "HTTP API", WEB_APPLICATION: "Web application", WORKER: "Worker", DATABASE: "Database", OTHER: "Other",
};

export const healthLabels: Record<HealthStatus, string> = {
  UNKNOWN: "Unknown", HEALTHY: "Healthy", DEGRADED: "Degraded", DOWN: "Down", PAUSED: "Paused",
};

export const outcomeLabels: Record<ObservationOutcome, string> = {
  SUCCESS: "Success", TARGET_FAILURE: "Target failure", INTERNAL_FAILURE: "Check error", SECURITY_REJECTED: "Check blocked",
};

export const checkErrorLabels: Record<CheckError, string> = {
  TIMEOUT: "Timed out",
  CONNECTION_FAILURE: "Connection failed",
  DNS_FAILURE: "Hostname lookup failed",
  HTTP_ERROR: "Unexpected HTTP status",
  TLS_ERROR: "TLS validation failed",
  SECURITY_BLOCKED: "Destination blocked",
  INVALID_CONFIGURATION: "Invalid configuration",
  CAPACITY_EXCEEDED: "Check capacity reached",
  INTERNAL_ERROR: "Check could not run",
};

export function monitoringPermissions(role: Organization["role"]) {
  return {
    manage: role === "OWNER" || role === "ADMIN" || role === "ENGINEER",
    deactivate: role === "OWNER" || role === "ADMIN",
  };
}

export function formatLatency(milliseconds: number | null | undefined) {
  return milliseconds == null ? "Unavailable" : `${milliseconds.toLocaleString("en-US")} ms`;
}

export const checkedAtFormat = new Intl.DateTimeFormat("en-GB", {
  dateStyle: "medium", timeStyle: "short", timeZone: "UTC",
});
