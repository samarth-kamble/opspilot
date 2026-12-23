"use client";

import { useState } from "react";
import { useTimeline, useAssociations } from "./hooks";
import Link from "next/link";
import { SettingsList } from "@/components/layouts/settings/settings-controls";
import { PageControls } from "@/components/shared/page-controls";
import { PagedTable, type TablePage } from "@/components/shared/paged-table";
import { TableCell } from "@/components/ui/table";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import { events, permissions, type AlertReference, type Role, type Status, type TimelineEvent } from "./contracts";
import { useIncident } from "./detail";
import { AssociateAlert, InvestigationNote } from "./forms";

type HistoryProps<T> = {
  role: Role; status: Status; id?: string; state: TablePage<T>; onPageChange?: (page: number) => void;
};

export function IncidentTimeline({ id, role, status, state, onPageChange }: HistoryProps<TimelineEvent>) {
  return <section className="space-y-5">
    <h2 className="text-lg font-semibold">Timeline</h2>
    <SettingsList label="timeline" state={state}>
      {({ items, page, hasNext }) => <>
        {items.length ? <ol className="ml-1.5 max-w-3xl space-y-6 border-l">
          {items.map(event => <li key={event.id} className="relative space-y-1 pl-5 text-sm">
            <span aria-hidden="true" className="absolute top-1 -left-1.5 size-3 rounded-full border-2 border-background bg-muted-foreground" />
            <div className="flex flex-wrap justify-between gap-2">
              <h3 className="font-medium">{events[event.eventType]}</h3>
              <span className="text-muted-foreground"><CheckedAt value={event.occurredAt} /></span>
            </div>
            <p className="text-xs break-all text-muted-foreground">
              {event.actorType === "SYSTEM" ? "System" : ["User", event.actorId].filter(Boolean).join(" · ")}
            </p>
            <p className="pt-1 whitespace-pre-wrap break-words">{event.message}</p>
          </li>)}
        </ol> : <p className="text-sm text-muted-foreground">No events recorded.</p>}
        <PageControls label="Timeline pagination" page={page} hasNext={hasNext && page < 1000} onPageChange={onPageChange} />
      </>}
    </SettingsList>
    {permissions(role, status).note && <InvestigationNote target={id ? { id, status } : undefined} />}
  </section>;
}

export function IncidentAlerts({ id, role, status, state, root, onPageChange }: HistoryProps<AlertReference> & { root: string }) {
  return <section className="space-y-5">
    <header className="flex flex-wrap items-center justify-between gap-3">
      <h2 className="text-lg font-semibold">Associated alerts</h2>
      {permissions(role, status).change && <AssociateAlert target={id ? { id, status } : undefined} />}
    </header>
    <PagedTable state={state} label="associated alerts" columns={["Alert ID", "Service ID", "Linked", "Linked by"]}
      empty="No alerts associated." onPageChange={onPageChange}>
      {link => <>
        <TableCell><Link className="underline underline-offset-4" href={root + "/alerts/" + link.alertId}>{link.alertId}</Link></TableCell>
        <TableCell>{link.serviceId}</TableCell>
        <TableCell><CheckedAt value={link.linkedAt} /></TableCell>
        <TableCell>{link.linkedBy ?? "System"}</TableCell>
      </>}
    </PagedTable>
  </section>;
}

export function Timeline() {
  const { role } = useWorkspace();
  const { id, status } = useIncident();
  const [page, setPage] = useState(0);
  return <IncidentTimeline id={id} role={role} status={status} state={useTimeline(id, page)} onPageChange={setPage} />;
}

export function AssociatedAlerts() {
  const { slug, role } = useWorkspace();
  const { id, status } = useIncident();
  const [page, setPage] = useState(0);
  return <IncidentAlerts root={workspacePath(slug)} id={id} role={role} status={status} state={useAssociations(id, page)} onPageChange={setPage} />;
}
