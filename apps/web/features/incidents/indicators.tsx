"use client";

import { useEffect, useRef, useState } from "react";
import { Check, Copy } from "lucide-react";
import { cn } from "@/lib/utils";
import type { Member } from "@/features/organizations/types/contracts";
import { statuses, type Incident, type Status } from "./contracts";

const statusDot: Record<Status, string> = {
  OPEN: "bg-critical",
  INVESTIGATING: "bg-info",
  MITIGATED: "bg-warning",
  RESOLVED: "bg-success",
};

export function IncidentStatusDot({
  value,
  className,
}: {
  value: Status;
  className?: string;
}) {
  return (
    <span
      className={cn(
        "inline-flex items-center gap-1.5 text-sm font-medium text-foreground",
        className,
      )}
    >
      <span
        aria-hidden="true"
        className={cn("size-2 shrink-0 rounded-full", statusDot[value])}
      />
      <span>{statuses[value]}</span>
    </span>
  );
}

export function shortId(id: string) {
  return id.length > 14 ? `${id.slice(0, 8)}…${id.slice(-4)}` : id;
}

export function CopyIdButton({
  value,
  label = "ID",
  compact = false,
}: {
  value: string;
  label?: string;
  compact?: boolean;
}) {
  const [copied, setCopied] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(
    () => () => {
      if (timer.current) clearTimeout(timer.current);
    },
    [],
  );

  async function copy() {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(true);
      if (timer.current) clearTimeout(timer.current);
      timer.current = setTimeout(() => setCopied(false), 1800);
    } catch {
      // Clipboard may be unavailable outside secure contexts.
    }
  }

  return (
    <button
      type="button"
      onClick={() => void copy()}
      title={copied ? "Copied" : `Copy ${label}: ${value}`}
      aria-label={copied ? `${label} copied` : `Copy ${label}`}
      className={cn(
        "inline-flex items-center gap-1 rounded-sm text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring",
        compact ? "p-0.5" : "font-mono text-xs tabular-nums",
      )}
    >
      {!compact && <span>{shortId(value)}</span>}
      {copied ? (
        <Check aria-hidden="true" className="size-3 text-success" />
      ) : (
        <Copy aria-hidden="true" className="size-3" />
      )}
    </button>
  );
}

export function MemberAvatar({
  name,
  fallback,
}: {
  name?: string | null;
  fallback?: string;
}) {
  const source = name?.trim() || fallback?.trim() || "?";
  const parts = source.split(/\s+/).filter(Boolean);
  const initials =
    parts.length >= 2
      ? (parts[0][0] + parts[parts.length - 1][0]).toUpperCase()
      : source.slice(0, 2).toUpperCase();
  return (
    <span
      aria-hidden="true"
      className="grid size-5 shrink-0 place-items-center rounded-full bg-secondary text-[10px] font-medium text-secondary-foreground"
    >
      {initials}
    </span>
  );
}

export function resolveMember(
  members: readonly Member[] | undefined,
  userId: string | null | undefined,
) {
  if (!userId || !members) return undefined;
  return members.find(
    (member) => member.userId.toLowerCase() === userId.toLowerCase(),
  );
}

export function formatDuration(fromIso: string, toIso: string) {
  const diffMs = new Date(toIso).getTime() - new Date(fromIso).getTime();
  if (!Number.isFinite(diffMs) || diffMs < 0) return undefined;
  if (diffMs < 60_000) {
    const seconds = Math.round(diffMs / 1000);
    return seconds <= 0 ? "<1s" : `${seconds}s`;
  }
  const totalMinutes = Math.round(diffMs / 60_000);
  const days = Math.floor(totalMinutes / 1440);
  const hours = Math.floor((totalMinutes % 1440) / 60);
  const minutes = totalMinutes % 60;
  if (days > 0) return hours > 0 ? `${days}d ${hours}h` : `${days}d`;
  if (hours > 0) return minutes > 0 ? `${hours}h ${minutes}m` : `${hours}h`;
  return `${minutes}m`;
}

const shortTimeFormat = new Intl.DateTimeFormat("en-GB", {
  hour: "2-digit",
  minute: "2-digit",
  hour12: false,
  timeZone: "UTC",
});

const shortDateTimeFormat = new Intl.DateTimeFormat("en-GB", {
  day: "2-digit",
  month: "short",
  hour: "2-digit",
  minute: "2-digit",
  hour12: false,
  timeZone: "UTC",
});

export function formatShortUtc(value: string, includeDate = false) {
  const date = new Date(value);
  if (!Number.isFinite(date.getTime())) return value;
  return `${(includeDate ? shortDateTimeFormat : shortTimeFormat).format(date)} UTC`;
}

export function LifecycleRail({ incident }: { incident: Incident }) {
  const isResolved = incident.status === "RESOLVED";
  const stages: { key: Status; label: string; at: string | null }[] = [
    { key: "OPEN", label: "Opened", at: incident.openedAt },
    { key: "INVESTIGATING", label: "Investigating", at: incident.investigatingAt },
    { key: "MITIGATED", label: "Mitigated", at: incident.mitigatedAt },
    { key: "RESOLVED", label: "Resolved", at: incident.resolvedAt },
  ];
  let lastTimestamp = incident.openedAt;

  return (
    <ol
      role="list"
      aria-label="Incident lifecycle progress"
      className="grid gap-4 border-b border-border pb-5 sm:grid-cols-4 sm:gap-0"
    >
      {stages.map((stage, index) => {
        const reached = !!stage.at;
        const skipped = !reached && isResolved && stage.key !== "RESOLVED";
        const delta =
          reached && index > 0 ? formatDuration(lastTimestamp, stage.at!) : undefined;
        if (reached && stage.at) lastTimestamp = stage.at;

        return (
          <li key={stage.key} className="relative min-w-0 sm:pr-4">
            <div className="flex items-center gap-2">
              <span
                aria-hidden="true"
                className={cn(
                  "size-2 shrink-0 rounded-full",
                  reached
                    ? stage.key === "RESOLVED"
                      ? "bg-success"
                      : "bg-foreground"
                    : "border border-border bg-background",
                )}
              />
              <span
                className={cn(
                  "text-xs font-medium",
                  reached ? "text-foreground" : "text-muted-foreground",
                )}
              >
                {stage.label}
              </span>
              {delta && (
                <span className="font-mono text-[11px] text-muted-foreground tabular-nums">
                  +{delta}
                </span>
              )}
              {index < stages.length - 1 && (
                <span
                  aria-hidden="true"
                  className="hidden h-px flex-1 bg-border sm:block"
                />
              )}
            </div>
            <p className="mt-1 pl-4 text-xs text-muted-foreground tabular-nums">
              {stage.at
                ? formatShortUtc(stage.at, false)
                : skipped
                  ? "Skipped"
                  : "Pending"}
            </p>
          </li>
        );
      })}
    </ol>
  );
}
