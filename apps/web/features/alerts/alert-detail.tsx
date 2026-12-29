"use client";

import Link from "next/link";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { ArrowLeft, Check, Copy } from "lucide-react";
import { queryView, useMonitoringScope } from "@/features/monitoring/hooks/use-monitoring";
import { useAcknowledgement, useAlertDetail, type AcknowledgementControl } from "./hooks";
import { SettingsList, type SettingsData } from "@/components/layouts/settings/settings-controls";
import { PagedTable, type TablePage } from "@/components/shared/paged-table";
import { TableCell } from "@/components/ui/table";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import { monitoringPermissions } from "@/features/monitoring/presentation";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import type { Organization } from "@/features/organizations/types/contracts";
import { cn } from "@/lib/utils";
import { alertTypes, evidenceLabels, sources, type AlertDetail, type Occurrence } from "./contracts";
import { AcknowledgeAction, Acknowledgement, Condition, Severity } from "./indicators";

function shortId(id: string) {
  return id.length > 14 ? `${id.slice(0, 8)}…${id.slice(-4)}` : id;
}

function formatDuration(fromIso: string, toIso: string) {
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

function CopyButton({ value, label = "ID", compact = false }: {
  value: string;
  label?: string;
  compact?: boolean;
}) {
  const [copied, setCopied] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => () => {
    if (timer.current) clearTimeout(timer.current);
  }, []);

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
        "inline-flex shrink-0 items-center gap-1 rounded-sm text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring",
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

function DetailRow({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex items-start justify-between gap-4">
      <dt className="shrink-0 text-muted-foreground">{label}</dt>
      <dd className="min-w-0 text-right text-foreground wrap-anywhere">{children ?? "Unavailable"}</dd>
    </div>
  );
}

function Metric({ label, value, sub }: { label: string; value: ReactNode; sub?: ReactNode }) {
  return (
    <div className="min-w-0 space-y-1">
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="text-sm font-medium text-foreground tabular-nums">{value}</dd>
      {sub && <p className="text-xs text-muted-foreground tabular-nums">{sub}</p>}
    </div>
  );
}

export function AlertDetails({ state, evidence, role, root, alertId, control, onPageChange }: {
  state: SettingsData<AlertDetail>;
  evidence: TablePage<Occurrence>;
  role: Organization["role"];
  root: string;
  alertId: string;
  control?: AcknowledgementControl;
  onPageChange?: (page: number) => void;
}) {
  const detail = state.status === "ready" ? state.data : null;
  const duration = detail?.resolvedAt ? formatDuration(detail.firstSeenAt, detail.resolvedAt) : undefined;

  return (
    <article className="min-w-0 space-y-6">
      <header className="sticky top-0 z-10 border-b border-border bg-background pt-2 pb-4">
        <div className="flex flex-wrap items-start justify-between gap-4">
          <div className="min-w-0 flex-1 space-y-2">
            <Link
              href={root + "/alerts"}
              className="inline-flex items-center gap-1 rounded-sm text-xs text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring"
            >
              <ArrowLeft className="size-3.5" aria-hidden="true" /> Alerts
            </Link>
            <div className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-2">
              <h1 className="text-2xl font-semibold tracking-tight wrap-anywhere sm:text-3xl">
                {detail?.title ?? "Alert details"}
              </h1>
              {detail && (
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
                  <Severity value={detail.severity} />
                  <Condition value={detail.status} />
                  <Acknowledgement alert={detail} />
                </div>
              )}
            </div>
            {detail && (
              <div className="flex flex-wrap items-center gap-x-2.5 gap-y-1 text-xs text-muted-foreground">
                <CopyButton value={detail.id} label="alert ID" />
                <span aria-hidden="true" className="text-border">·</span>
                <Link
                  href={root + "/services/" + detail.serviceId}
                  className="text-foreground underline decoration-border underline-offset-4 transition-colors hover:decoration-foreground focus-visible:outline-2 focus-visible:outline-ring"
                >
                  {detail.serviceName}
                </Link>
                <span aria-hidden="true" className="text-border">·</span>
                <span>{sources[detail.source]}</span>
                {duration && (
                  <>
                    <span aria-hidden="true" className="text-border">·</span>
                    <span className="tabular-nums">Resolved in {duration}</span>
                  </>
                )}
              </div>
            )}
          </div>
          {detail && monitoringPermissions(role).manage && (
            <div className="shrink-0 pt-5 sm:pt-6">
              <AcknowledgeAction control={control} alert={detail} />
            </div>
          )}
        </div>
      </header>

      {state.status === "unavailable" ? (
        <div className="space-y-2">
          <p className="text-sm text-muted-foreground">Alert details aren’t available yet.</p>
          <code className="text-xs wrap-anywhere">{alertId}</code>
        </div>
      ) : (
        <SettingsList state={state} label="alert details">
          {(alert) => {
            const resolvedDuration = alert.resolvedAt ? formatDuration(alert.firstSeenAt, alert.resolvedAt) : undefined;
            return (
              <div className="grid min-w-0 items-start gap-8 xl:grid-cols-[minmax(0,1fr)_20rem]">
                <div className="min-w-0 space-y-6">
                  <section aria-labelledby="alert-summary-heading" className="space-y-5 border-b border-border pb-6">
                    <div className="space-y-1.5">
                      <h2 id="alert-summary-heading" className="text-xs font-medium text-muted-foreground">
                        Summary
                      </h2>
                      <p className="max-w-[68ch] text-sm leading-6 whitespace-pre-wrap wrap-anywhere text-foreground">
                        {alert.description || "No description provided."}
                      </p>
                    </div>

                    <dl className="grid gap-5 border-t border-border pt-5 sm:grid-cols-2 lg:grid-cols-4">
                      <Metric label="First seen" value={<CheckedAt value={alert.firstSeenAt} />} />
                      <Metric label="Last seen" value={<CheckedAt value={alert.lastSeenAt} />} />
                      {alert.status === "RESOLVED" ? (
                        <Metric
                          label="Resolved at"
                          value={<CheckedAt value={alert.resolvedAt} />}
                          sub={resolvedDuration ? `Duration ${resolvedDuration}` : undefined}
                        />
                      ) : (
                        <Metric label="Alert type" value={alertTypes[alert.alertType]} />
                      )}
                      <Metric
                        label="Occurrences"
                        value={alert.occurrenceCount.toLocaleString("en-US")}
                        sub={alert.status === "RESOLVED" && alert.resolutionReason
                          ? evidenceLabels[alert.resolutionReason]
                          : undefined}
                      />
                    </dl>
                  </section>

                  <section aria-labelledby="alert-evidence-heading" className="min-w-0 space-y-4">
                    <div className="space-y-1">
                      <h2 id="alert-evidence-heading" className="text-base font-semibold">
                        Occurrence evidence
                      </h2>
                      <p className="text-sm text-muted-foreground">
                        {alert.occurrenceCount} abnormal condition {alert.occurrenceCount === 1 ? "occurrence" : "occurrences"}.
                        {" "}Individual failed probes can belong to the same occurrence.
                      </p>
                    </div>
                    <PagedTable
                      label="occurrences"
                      state={evidence}
                      onPageChange={onPageChange}
                      columns={["Observed", "Evidence", "HTTP status", "Diagnostic"]}
                      empty="No occurrence evidence recorded."
                    >
                      {(entry) => (
                        <>
                          <TableCell className="tabular-nums text-muted-foreground">
                            <CheckedAt value={entry.observedAt} />
                          </TableCell>
                          <TableCell className="font-medium text-foreground">
                            {evidenceLabels[entry.eventType]}
                          </TableCell>
                          <TableCell className="font-mono text-xs tabular-nums">
                            {entry.httpStatusCode ?? "Unavailable"}
                          </TableCell>
                          <TableCell className="font-mono text-xs text-muted-foreground">
                            {entry.errorType ?? "Unavailable"}
                          </TableCell>
                        </>
                      )}
                    </PagedTable>
                  </section>
                </div>

                <aside
                  aria-label="Alert metadata"
                  className="min-w-0 space-y-5 border-t border-border pt-6 xl:sticky xl:top-32 xl:border-t-0 xl:border-l xl:pt-0 xl:pl-6"
                >
                  <h2 className="text-sm font-medium text-foreground">Details</h2>

                  <dl className="space-y-3 text-xs">
                    <DetailRow label="Service">
                      <Link
                        href={root + "/services/" + alert.serviceId}
                        className="underline decoration-border underline-offset-4 transition-colors hover:decoration-foreground focus-visible:outline-2 focus-visible:outline-ring"
                      >
                        {alert.serviceName}
                      </Link>
                    </DetailRow>
                    <DetailRow label="Source">{sources[alert.source]}</DetailRow>
                    <DetailRow label="Alert type">{alertTypes[alert.alertType]}</DetailRow>
                    <DetailRow label="Alert ID">
                      <span className="flex min-w-0 items-center justify-end gap-1">
                        <code className="truncate font-mono text-[11px]" title={alert.id}>{alert.id}</code>
                        <CopyButton value={alert.id} label="alert ID" compact />
                      </span>
                    </DetailRow>
                  </dl>

                  <dl className="space-y-3 border-t border-border pt-4 text-xs">
                    <DetailRow label="Opening evidence">
                      {alert.opening ? (
                        <span className="block space-y-0.5">
                          <span className="block">{evidenceLabels[alert.opening.eventType]}</span>
                          <span className="block text-muted-foreground tabular-nums">
                            <CheckedAt value={alert.opening.observedAt} />
                          </span>
                        </span>
                      ) : "Unavailable"}
                    </DetailRow>
                  </dl>

                  <dl className="space-y-3 border-t border-border pt-4 text-xs">
                    <DetailRow label="Acknowledged by">
                      {alert.acknowledgedBy ? (
                        <code className="font-mono text-[11px] break-all">{alert.acknowledgedBy}</code>
                      ) : (
                        <span className="text-muted-foreground">Unavailable</span>
                      )}
                    </DetailRow>
                    <DetailRow label="Acknowledged at">
                      {alert.acknowledgedAt ? (
                        <span className="tabular-nums"><CheckedAt value={alert.acknowledgedAt} /></span>
                      ) : (
                        <span className="text-muted-foreground">Unavailable</span>
                      )}
                    </DetailRow>
                  </dl>

                  {alert.status === "RESOLVED" && (
                    <dl className="space-y-3 border-t border-border pt-4 text-xs">
                      <DetailRow label="Resolved at">
                        <span className="tabular-nums"><CheckedAt value={alert.resolvedAt} /></span>
                      </DetailRow>
                      <DetailRow label="Resolution reason">
                        {alert.resolutionReason ? evidenceLabels[alert.resolutionReason] : "Unavailable"}
                      </DetailRow>
                      <DetailRow label="Acknowledgement history">
                        Locked after resolution
                      </DetailRow>
                    </dl>
                  )}
                </aside>
              </div>
            );
          }}
        </SettingsList>
      )}
    </article>
  );
}

export function AlertDetailPage({ alertId }: { alertId: string }) {
  const { scope, enabled } = useMonitoringScope();
  return enabled ? <WorkspaceDetail key={scope.auth + alertId} alertId={alertId} /> : null;
}

function WorkspaceDetail({ alertId }: { alertId: string }) {
  const { slug, role } = useWorkspace();
  const [page, setPage] = useState(0);
  const { detail, evidence } = useAlertDetail(alertId, page);
  const control = useAcknowledgement();
  return (
    <AlertDetails
      alertId={alertId}
      state={queryView(detail, "alert")}
      evidence={queryView(evidence, "evidence")}
      role={role}
      root={workspacePath(slug)}
      control={control}
      onPageChange={setPage}
    />
  );
}
