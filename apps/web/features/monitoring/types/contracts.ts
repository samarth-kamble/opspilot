export const environments = ["PRODUCTION", "STAGING", "DEVELOPMENT", "TEST"] as const;
export const serviceTypes = ["HTTP_API", "WEB_APPLICATION", "WORKER", "DATABASE", "OTHER"] as const;
export const healthStatuses = ["UNKNOWN", "HEALTHY", "DEGRADED", "DOWN", "PAUSED"] as const;
export const checkMethods = ["GET", "HEAD"] as const;

export type Environment = typeof environments[number];
export type ServiceType = typeof serviceTypes[number];
export type HealthStatus = typeof healthStatuses[number];
export type CheckMethod = typeof checkMethods[number];

export type Service = {
  id: string;
  name: string;
  slug: string;
  description: string | null;
  environment: Environment;
  serviceType: ServiceType;
  baseUrl: string | null;
  active: boolean;
};

export type ServiceHealth = {
  status: HealthStatus;
  consecutiveFailures: number;
  consecutiveSuccesses: number;
  lastCheckedAt: string | null;
  lastSuccessAt: string | null;
  lastFailureAt: string | null;
  lastResponseTimeMs: number | null;
};

export type HealthConfiguration = {
  endpointUrl: string;
  method: CheckMethod;
  expectedStatusMin: number;
  expectedStatusMax: number;
  intervalSeconds: number;
  timeoutMs: number;
  failureThreshold: number;
  recoveryThreshold: number;
  enabled: boolean;
};

export type ObservationOutcome = "SUCCESS" | "TARGET_FAILURE" | "INTERNAL_FAILURE" | "SECURITY_REJECTED";
export type CheckError = "TIMEOUT" | "CONNECTION_FAILURE" | "DNS_FAILURE" | "HTTP_ERROR" | "TLS_ERROR"
  | "SECURITY_BLOCKED" | "INVALID_CONFIGURATION" | "CAPACITY_EXCEEDED" | "INTERNAL_ERROR";

export type HealthObservation = {
  id: string;
  outcomeKind: ObservationOutcome;
  checkedAt: string;
  statusCode: number | null;
  responseTimeMs: number | null;
  errorType: CheckError | null;
};

export type PageSlice<T> = { items: readonly T[]; page: number; size: number; hasNext: boolean };

export type ServiceFilters = { search: string; environment: Environment | ""; serviceType: ServiceType | ""; status: HealthStatus | "" };
export type ServiceListParams = { includeInactive?: boolean; page: number; size: number; search?: string; environment?: Environment;
  serviceType?: ServiceType; status?: HealthStatus };
export type HistoryDates = { from: string; to: string };
export type HistoryParams = { page: number; size: number; from?: string; to?: string };
