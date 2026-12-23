import type { AcknowledgementControl } from "./hooks";
import { Bell, BellOff, CircleCheck, Radio } from "lucide-react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { conditions, severities, type Alert } from "./contracts";

const tone = {
  CRITICAL: "bg-critical text-critical-foreground",
  HIGH: "bg-warning text-warning-foreground",
  MEDIUM: "bg-info text-info-foreground",
  LOW: "bg-secondary text-secondary-foreground",
  INFO: "border-border bg-background text-foreground",
};

export function Severity({ value }: { value: Alert["severity"] }) {
  return <Badge className={"rounded-md " + tone[value]}>{severities[value]}</Badge>;
}

export function Condition({ value }: { value: Alert["status"] }) {
  const firing = value === "FIRING";
  const Icon = firing ? Radio : CircleCheck;
  return <span className="inline-flex items-center gap-1.5 text-sm font-medium">
    <Icon aria-hidden="true" className={firing ? "size-4 text-critical" : "size-4 text-muted-foreground"} />
    {conditions[value]}
  </span>;
}

export function Acknowledgement({ alert }: { alert: Alert }) {
  const Icon = alert.acknowledged ? BellOff : Bell;
  return <span className="inline-flex items-center gap-1.5 text-sm">
    <Icon className="size-4 text-muted-foreground" aria-hidden="true" />
    {alert.acknowledged ? "Acknowledged" : "Unacknowledged"}
  </span>;
}

export function AcknowledgeAction({ alert, control }: { alert: Alert; control?: AcknowledgementControl }) {
  if (alert.status === "RESOLVED") return null;
  const action = alert.acknowledged ? "Unacknowledge" : "Acknowledge";
  return <Button type="button" variant="outline" disabled={!control || control.pending} aria-label={action + " " + alert.title}
    onClick={() => control?.submit(alert)}>{action}</Button>;
}
