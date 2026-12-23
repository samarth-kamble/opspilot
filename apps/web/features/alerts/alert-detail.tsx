"use client";

import Link from "next/link";
import { useState } from "react";
import { queryView, useMonitoringScope } from "@/features/monitoring/hooks/use-monitoring";
import { useAcknowledgement, useAlertDetail, type AcknowledgementControl } from "./hooks";
import type { ReactNode } from "react";
import { ArrowLeft } from "lucide-react";
import { SettingsList, type SettingsData } from "@/components/layouts/settings/settings-controls";
import { PagedTable, type TablePage } from "@/components/shared/paged-table";
import { TableCell } from "@/components/ui/table";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import { monitoringPermissions } from "@/features/monitoring/presentation";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import type { Organization } from "@/features/organizations/types/contracts";
import { alertTypes, evidenceLabels, sources, type AlertDetail, type Occurrence } from "./contracts";
import { AcknowledgeAction, Acknowledgement, Condition, Severity } from "./indicators";

function Fact({ label, children }: { label: string; children: ReactNode }) {
  return <div className="min-w-0 space-y-1">
    <dt className="text-xs text-muted-foreground">{label}</dt>
    <dd className="text-sm wrap-anywhere">{children ?? "Unavailable"}</dd>
  </div>;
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
  return (
    <article className="min-w-0 space-y-6">
      <header className="sticky top-0 z-10 flex flex-wrap items-center justify-between gap-3 border-b bg-background py-4">
        <div className="min-w-0 flex-1 space-y-2">
          <Link href={root + "/alerts"} className="inline-flex items-center gap-1 text-sm text-muted-foreground hover:underline">
            <ArrowLeft className="size-4" aria-hidden="true" /> Alerts
          </Link>
          <h1 className="line-clamp-2 text-xl font-semibold tracking-tight wrap-anywhere">{detail?.title ?? "Alert details"}</h1>
          {detail && <div className="flex flex-wrap items-center gap-3">
            <Severity value={detail.severity} /><Condition value={detail.status} /><Acknowledgement alert={detail} />
          </div>}
        </div>
        {detail && monitoringPermissions(role).manage && <AcknowledgeAction control={control} alert={detail} />}
      </header>
      {state.status === "unavailable" ? <div className="space-y-2">
        <p className="text-sm text-muted-foreground">Alert details aren’t available yet.</p>
        <code className="text-xs wrap-anywhere">{alertId}</code>
      </div> : <SettingsList state={state} label="alert details">
        {(alert) => <>
          <section className="space-y-4">
            <h2 className="font-semibold">General information</h2>
            {alert.description && <p className="text-sm whitespace-pre-wrap wrap-anywhere">{alert.description}</p>}
            <dl className="grid gap-5 sm:grid-cols-2 xl:grid-cols-3">
              <Fact label="Service"><Link href={root + "/services/" + alert.serviceId} className="underline underline-offset-4">{alert.serviceName}</Link></Fact>
              <Fact label="Source">{sources[alert.source]}</Fact>
              <Fact label="Alert type">{alertTypes[alert.alertType]}</Fact>
              <Fact label="First seen"><CheckedAt value={alert.firstSeenAt} /></Fact>
              <Fact label="Last seen"><CheckedAt value={alert.lastSeenAt} /></Fact>
              <Fact label="Opening evidence">{alert.opening && <>
                {evidenceLabels[alert.opening.eventType]}<br /><CheckedAt value={alert.opening.observedAt} />
              </>}</Fact>
              <Fact label="Acknowledged by">{alert.acknowledgedBy && <code>{alert.acknowledgedBy}</code>}</Fact>
              <Fact label="Acknowledged at"><CheckedAt value={alert.acknowledgedAt} /></Fact>
              <Fact label="Alert ID"><code>{alert.id}</code></Fact>
              {alert.status === "RESOLVED" && <>
                <Fact label="Resolved at"><CheckedAt value={alert.resolvedAt} /></Fact>
                <Fact label="Resolution reason">{alert.resolutionReason && evidenceLabels[alert.resolutionReason]}</Fact>
                <Fact label="Acknowledgement history">Locked after resolution</Fact>
              </>}
            </dl>
          </section>
          <section className="space-y-4 border-t pt-6">
            <h2 className="font-semibold">Occurrence evidence</h2>
            <p className="text-sm text-muted-foreground">
              {alert.occurrenceCount} abnormal condition {alert.occurrenceCount === 1 ? "occurrence" : "occurrences"}.
              {" "}Individual failed probes can belong to the same occurrence.
            </p>
            <PagedTable label="occurrences" state={evidence} onPageChange={onPageChange}
              columns={["Observed", "Evidence", "HTTP status", "Diagnostic"]} empty="No occurrence evidence recorded.">
              {(entry) => <>
                <TableCell><CheckedAt value={entry.observedAt} /></TableCell>
                <TableCell>{evidenceLabels[entry.eventType]}</TableCell>
                <TableCell>{entry.httpStatusCode ?? "Unavailable"}</TableCell>
                <TableCell>{entry.errorType ?? "Unavailable"}</TableCell>
              </>}
            </PagedTable>
          </section>
        </>}
      </SettingsList>}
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
  return <AlertDetails alertId={alertId} state={queryView(detail, "alert")} evidence={queryView(evidence, "evidence")}
    role={role} root={workspacePath(slug)} control={control} onPageChange={setPage} />;
}
