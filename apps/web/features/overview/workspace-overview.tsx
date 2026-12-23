"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import type { ReactNode } from "react";
import { ArrowUpRight } from "lucide-react";
import { SettingsList } from "@/components/layouts/settings/settings-controls";
import type { Alert } from "@/features/alerts/contracts";
import { useAlerts } from "@/features/alerts/hooks";
import { Severity } from "@/features/alerts/indicators";
import { statuses, type Incident, type Role } from "@/features/incidents/contracts";
import { MetadataDialog } from "@/features/incidents/forms";
import { ActionContext, useIncidentActions, useIncidentListQuery } from "@/features/incidents/hooks";
import { CheckedAt, HealthStatusBadge } from "@/features/monitoring/components/health-status";
import { RegisterService } from "@/features/monitoring/components/register-service";
import { useMonitoringScope, useServices } from "@/features/monitoring/hooks/use-monitoring";
import { environmentLabels, monitoringPermissions, serviceTypeLabels } from "@/features/monitoring/presentation";
import type { Service } from "@/features/monitoring/types/contracts";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import { activeIncidents, attention, feed, healthIssues, overviewFilters as filters, type Feed, type HealthIssue } from "./data";

const focus = "rounded-sm focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring";

function Queue<T extends { id: string }>({ title, href, label, state, empty, children }: {
  title: string; href: string; label: string; state: Feed<T>; empty: string; children: (item: T) => ReactNode;
}) {
  return <section aria-label={title} className="min-w-0">
    <div className="flex flex-wrap items-center justify-between gap-x-3 border-b pb-2">
      <h2 className="text-base font-semibold">{title}</h2>
      <Link href={href} className={focus + " inline-flex min-h-9 items-center gap-1 text-sm text-muted-foreground hover:text-foreground"}>
        All {label} <ArrowUpRight className="size-4" aria-hidden="true" />
      </Link>
    </div>
    {state.warning && <p role="status" className="pt-3 text-sm text-muted-foreground">{state.warning}</p>}
    {state.status === "unavailable"
      ? <p role="status" className="py-4 text-sm text-muted-foreground">{title} temporarily unavailable.</p>
      : <SettingsList state={state} label={label} renderState={message => <div className="py-4">{message}</div>}>
          {rows => rows.length ? <ul className="divide-y">
            {rows.slice(0, 5).map(row => <li key={row.id}>
              <Link href={href + "/" + row.id}
                className={focus + " group flex min-h-16 flex-wrap items-center justify-between gap-x-3 gap-y-1 py-3 text-sm"}>
                {children(row)}
              </Link>
            </li>)}
          </ul> : <p className="py-4 text-sm text-muted-foreground">{empty}</p>}
        </SettingsList>}
  </section>;
}

function RowTitle({ title, children }: { title: string; children: ReactNode }) {
  return <span className="min-w-0 flex-1 basis-40 space-y-1 wrap-anywhere">
    <span className="block font-medium group-hover:underline">{title}</span>
    <span className="block text-xs text-muted-foreground">{children}</span>
  </span>;
}

function incidentRow(item: Incident) {
  return <>
    <RowTitle title={item.title}>Opened <CheckedAt value={item.openedAt} /></RowTitle>
    <span className="inline-flex items-center gap-2">{statuses[item.status]} <Severity value={item.severity} /></span>
  </>;
}

export function Overview({ root, role, actions, active, recent, alerts, services, issues }: {
  root: string; role: Role; actions: ReactNode; active: Feed<Incident>; recent: Feed<Incident>;
  alerts: Feed<Alert>; services: Feed<Service>; issues: Feed<HealthIssue>;
}) {
  const incidentsHref = root + "/incidents";
  const servicesHref = root + "/services";
  return <section className="min-w-0 space-y-6" aria-labelledby="overview-heading">
    <header className="flex flex-wrap items-center justify-between gap-3">
      <h1 id="overview-heading" className="text-2xl font-semibold tracking-tight sm:text-3xl">Overview</h1>
      {monitoringPermissions(role).manage && <div className="flex flex-wrap gap-2">{actions}</div>}
    </header>
    <div className="grid min-w-0 gap-8 lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
      <div className="min-w-0 space-y-6">
        <Queue title="Active incidents" href={incidentsHref} label="incidents" state={active}
          empty="No active incidents.">{incidentRow}</Queue>
        <Queue title="Unacknowledged firing alerts" href={root + "/alerts"} label="alerts" state={alerts}
          empty="No firing alerts awaiting acknowledgement.">
          {alert => <>
            <RowTitle title={alert.title}>{alert.serviceName} · Last seen <CheckedAt value={alert.lastSeenAt} /></RowTitle>
            <Severity value={alert.severity} />
          </>}
        </Queue>
        <Queue title="Recently opened incidents" href={incidentsHref} label="incidents" state={recent}
          empty="No incidents have been opened.">{incidentRow}</Queue>
      </div>
      <div className="min-w-0 space-y-6">
        <Queue title="Service health issues" href={servicesHref} label="services" state={issues}
          empty="No down or degraded services.">
          {service => <>
            <RowTitle title={service.name}>{environmentLabels[service.environment]}</RowTitle>
            <HealthStatusBadge status={service.status} />
          </>}
        </Queue>
        <Queue title="Registered services" href={servicesHref} label="services" state={services}
          empty="No active services registered.">
          {service => <>
            <RowTitle title={service.name}>{serviceTypeLabels[service.serviceType]}</RowTitle>
            <span className="text-muted-foreground">{environmentLabels[service.environment]}</span>
          </>}
        </Queue>
      </div>
    </div>
  </section>;
}

function QuickActions({ root }: { root: string }) {
  const router = useRouter();
  const actions = useIncidentActions();
  const services = root + "/services";
  return <>
    <RegisterService basePath={services} onRecover={() => router.push(services)} />
    <ActionContext.Provider value={actions}><MetadataDialog /></ActionContext.Provider>
  </>;
}

function ConnectedOverview() {
  const { slug, role } = useWorkspace();
  const root = workspacePath(slug);
  const open = useIncidentListQuery(filters.open, 0);
  const investigating = useIncidentListQuery(filters.investigating, 0);
  const mitigated = useIncidentListQuery(filters.mitigated, 0);
  const recent = useIncidentListQuery(filters.recent, 0);
  const alerts = useAlerts(attention, 0);
  const down = useServices(filters.down);
  const degraded = useServices(filters.degraded);
  const services = useServices(filters.services);

  return <Overview root={root} role={role} actions={<QuickActions root={root} />}
    active={activeIncidents([feed(open, "incidents"), feed(investigating, "incidents"), feed(mitigated, "incidents")])}
    recent={feed(recent, "incidents")} alerts={feed(alerts, "alerts")}
    issues={healthIssues(feed(down, "services"), feed(degraded, "services"))}
    services={feed(services, "services")} />;
}

export function WorkspaceOverview() {
  const { enabled, scope } = useMonitoringScope();
  return enabled ? <ConnectedOverview key={scope.auth} /> : null;
}
