"use client";

import { createContext, useContext, type ReactNode } from "react";
import { usePathname } from "next/navigation";
import { SettingsList } from "@/components/layouts/settings/settings-controls";
import { DetailNavigation } from "@/components/shared/detail-navigation";
import { ActionContext, useIncidentActions, useIncidentDetail } from "./hooks";
import { Severity } from "@/features/alerts/indicators";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { incidentSections, workspacePath } from "@/features/organizations/workspace-route";
import type { Member } from "@/features/organizations/types/contracts";
import { permissions, sources, statuses, type Incident, type Role } from "./contracts";
import { Assignment, Lifecycle, MetadataDialog } from "./forms";

const IncidentContext = createContext<Incident | null>(null);
export function useIncident() {
  const incident = useContext(IncidentContext);
  if (!incident) throw new Error("Incident context is unavailable.");
  return incident;
}

export function IncidentHeader({ incident, role, detailsHref, pathname }: {
  incident?: Incident; role: Role; detailsHref: string; pathname: string;
}) {
  return <header className="space-y-4 border-b border-border">
    <div className="flex flex-wrap items-center justify-between gap-3">
      <div className="flex min-w-0 flex-wrap items-center gap-3">
        <h1 className="text-2xl font-semibold tracking-tight break-words sm:text-3xl">{incident?.title ?? "Incident details"}</h1>
        {incident && <><Severity value={incident.severity} /><span className="text-sm font-medium">{statuses[incident.status]}</span></>}
      </div>
      {incident && permissions(role, incident.status).change && <div className="flex flex-wrap gap-2">
        <MetadataDialog incident={incident} />
        <Lifecycle incident={incident} />
      </div>}
    </div>
    <DetailNavigation label="Incident sections" sections={incidentSections} detailsHref={detailsHref} pathname={pathname} />
  </header>;
}

export function IncidentLayout({ incidentId, children }: {
  incidentId: string; children: ReactNode;
}) {
  const state = useIncidentDetail(incidentId);
  const actions = useIncidentActions();
  const pathname = usePathname();
  const { slug, role, id } = useWorkspace();
  const detailsHref = workspacePath(slug) + "/incidents/" + incidentId;
  const section = incidentSections.find(item => pathname === detailsHref + "/" + item.section);
  const unavailable = section ? section.label + " unavailable." : "Incident details are unavailable.";
  const incident = state.status === "ready" && state.data.organizationId === id &&
    state.data.id.toLowerCase() === incidentId.toLowerCase() ? state.data : undefined;
  return <ActionContext.Provider key={incidentId} value={actions}>
    <div className="min-w-0 space-y-6">
      <IncidentHeader {...{ incident, role, detailsHref, pathname }} />
      {incident ? <IncidentContext.Provider value={incident}>{children}</IncidentContext.Provider>
        : state.status === "loading" || state.status === "error"
          ? <SettingsList state={state} label="incident">{() => null}</SettingsList>
          : <p className="text-sm text-muted-foreground">{unavailable}</p>}
    </div>
  </ActionContext.Provider>;
}

export function IncidentOverview({ incident, role, members }: { incident: Incident; role: Role; members?: readonly Member[] }) {
  const assignee = members?.find(member => member.userId === incident.assignedTo);
  return <div className="grid gap-8 lg:grid-cols-[minmax(0,1fr)_minmax(19rem,24rem)]">
    <section className="space-y-6">
      {([["Description", incident.description || "No description provided."], ["Root cause", incident.rootCause],
        ["Resolution summary", incident.resolutionSummary]] as const).map(([label, text]) => text && <div key={label}>
          <h2 className="mb-2 font-medium">{label}</h2>
          <p className="text-sm leading-6 whitespace-pre-wrap break-words">{text}</p>
        </div>)}
    </section>
    <section className="space-y-4 border-t pt-5 lg:border-t-0 lg:border-l lg:pt-0 lg:pl-6">
      <h2 className="font-medium">Assigned engineer</h2>
      <p className="text-sm break-all">{assignee?.name ?? incident.assignedTo ?? "Unassigned"}</p>
      {permissions(role, incident.status).change && <div className="flex flex-wrap gap-2">
        <Assignment incident={incident} />
      </div>}
      <dl className="space-y-3 border-t pt-4 text-sm">
        <div className="flex justify-between gap-2"><dt className="text-muted-foreground">Source</dt><dd>{sources[incident.source]}</dd></div>
        {([["Opened", incident.openedAt], ["Investigating", incident.investigatingAt], ["Mitigated", incident.mitigatedAt],
          ["Resolved", incident.resolvedAt]] as const).map(([label, value]) => value && <div key={label} className="flex flex-wrap justify-between gap-2">
            <dt className="text-muted-foreground">{label}</dt><dd><CheckedAt value={value} /></dd>
          </div>)}
      </dl>
    </section>
  </div>;
}

export function Overview() {
  const incident = useIncident();
  const { role } = useWorkspace();
  return <IncidentOverview incident={incident} role={role} />;
}
