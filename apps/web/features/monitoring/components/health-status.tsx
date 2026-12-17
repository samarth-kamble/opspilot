import { Badge } from "@/components/ui/badge";
import { checkedAtFormat, healthLabels, outcomeLabels } from "../presentation";
import type { HealthStatus, ObservationOutcome } from "../types/contracts";

const healthTone = {
  UNKNOWN: "bg-secondary text-secondary-foreground",
  HEALTHY: "bg-success text-success-foreground",
  DEGRADED: "bg-warning text-warning-foreground",
  DOWN: "bg-critical text-critical-foreground",
  PAUSED: "bg-secondary text-secondary-foreground",
} satisfies Record<HealthStatus, string>;

const outcomeTone = {
  SUCCESS: healthTone.HEALTHY,
  TARGET_FAILURE: healthTone.DOWN,
  INTERNAL_FAILURE: healthTone.DEGRADED,
  SECURITY_REJECTED: healthTone.UNKNOWN,
} satisfies Record<ObservationOutcome, string>;

export function HealthStatusBadge({ status }: { status: HealthStatus }) {
  return <Badge className={`rounded-md ${healthTone[status]}`}>{healthLabels[status]}</Badge>;
}

export function OutcomeBadge({ outcome }: { outcome: ObservationOutcome }) {
  return <Badge className={`rounded-md ${outcomeTone[outcome]}`}>{outcomeLabels[outcome]}</Badge>;
}

export function CheckedAt({ value }: { value?: string | null }) {
  return value ? <time dateTime={value}>{checkedAtFormat.format(new Date(value))} UTC</time> : <span>Unavailable</span>;
}
