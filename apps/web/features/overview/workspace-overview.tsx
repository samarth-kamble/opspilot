"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import type { ReactNode } from "react";
import { ArrowUpRight } from "lucide-react";
import { SettingsList } from "@/components/layouts/settings/settings-controls";
import type { Alert } from "@/features/alerts/contracts";
import { useAlerts } from "@/features/alerts/hooks";
import { Severity } from "@/features/alerts/indicators";
import { type Incident, type Role } from "@/features/incidents/contracts";
import { MetadataDialog } from "@/features/incidents/forms";
import { ActionContext, useIncidentActions, useIncidentListQuery } from "@/features/incidents/hooks";
import { IncidentStatusDot, shortId } from "@/features/incidents/indicators";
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
  title: string;
  href: string;
  label: string;
  state: Feed<T>;
  empty: string;
  children: (item: T) => ReactNode;
}) {
  const count = state.status === "ready" ? state.data.length : undefined;

  return (
    <section
      aria-label={title}
      className="min-w-0 overflow-hidden rounded-lg border border-border bg-card"
    >
      <div className="flex flex-wrap items-center justify-between gap-x-3 border-b border-border bg-muted/40 px-4 py-3">
        <div className="flex items-center gap-2">
          <h2 className="text-sm font-semibold text-foreground">{title}</h2>
          {count !== undefined && count > 0 && (
            <span className="rounded-sm bg-secondary px-1.5 py-0.5 text-[11px] font-medium text-muted-surface-foreground tabular-nums">
              {count}
            </span>
          )}
        </div>
        <Link
          href={href}
          className={focus + " inline-flex items-center gap-1 text-xs font-medium text-muted-foreground transition-colors hover:text-foreground"}
        >
          All {label} <ArrowUpRight className="size-3.5" aria-hidden="true" />
        </Link>
      </div>
      {state.warning && (
        <p role="status" className="border-b border-border bg-background px-4 py-2.5 text-xs text-muted-foreground">
          {state.warning}
        </p>
      )}
      {state.status === "unavailable" ? (
        <p role="status" className="px-4 py-5 text-sm text-muted-foreground">
          {title} temporarily unavailable.
        </p>
      ) : (
        <SettingsList state={state} label={label} renderState={message => <div className="px-4 py-5">{message}</div>}>
          {rows => rows.length ? (
            <ul className="divide-y divide-border">
              {rows.slice(0, 5).map(row => (
                <li key={row.id}>
                  <Link
                    href={href + "/" + row.id}
                    className={focus + " group flex min-h-14 flex-wrap items-center justify-between gap-x-4 gap-y-1.5 px-4 py-3 text-sm transition-colors hover:bg-muted/30"}
                  >
                    {children(row)}
                  </Link>
                </li>
              ))}
            </ul>
          ) : (
            <p className="px-4 py-5 text-sm text-muted-foreground">{empty}</p>
          )}
        </SettingsList>
      )}
    </section>
  );
}

function RowTitle({ title, children }: { title: string; children: ReactNode }) {
  return (
    <span className="min-w-0 flex-1 basis-40 space-y-0.5 wrap-anywhere">
      <span className="block font-medium text-foreground underline-offset-4 group-hover:underline">
        {title}
      </span>
      <span className="block text-xs text-muted-foreground">{children}</span>
    </span>
  );
}

function incidentRow(item: Incident) {
  return (
    <>
      <RowTitle title={item.title}>
        <span className="font-mono">{shortId(item.id)}</span>
        <span aria-hidden="true" className="mx-1.5 text-border">·</span>
        <span className="tabular-nums">Opened <CheckedAt value={item.openedAt} /></span>
      </RowTitle>
      <span className="inline-flex shrink-0 items-center gap-3">
        <IncidentStatusDot value={item.status} className="text-xs" />
        <Severity value={item.severity} />
      </span>
    </>
  );
}

export function Overview({ root, role, actions, active, recent, alerts, services, issues }: {
  root: string;
  role: Role;
  actions: ReactNode;
  active: Feed<Incident>;
  recent: Feed<Incident>;
  alerts: Feed<Alert>;
  services: Feed<Service>;
  issues: Feed<HealthIssue>;
}) {
  const incidentsHref = root + "/incidents";
  const servicesHref = root + "/services";

  return (
    <section className="min-w-0 space-y-6" aria-labelledby="overview-heading">
      <header className="flex flex-wrap items-center justify-between gap-4 border-b border-border pb-5">
        <h1 id="overview-heading" className="text-2xl font-semibold tracking-tight sm:text-3xl">
          Overview
        </h1>
        {monitoringPermissions(role).manage && (
          <div className="flex flex-wrap items-center gap-2">{actions}</div>
        )}
      </header>

      <div className="grid min-w-0 gap-6 lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
        <div className="min-w-0 space-y-6">
          <Queue
            title="Active incidents"
            href={incidentsHref}
            label="incidents"
            state={active}
            empty="No active incidents."
          >
            {incidentRow}
          </Queue>
          <Queue
            title="Unacknowledged firing alerts"
            href={root + "/alerts"}
            label="alerts"
            state={alerts}
            empty="No firing alerts awaiting acknowledgement."
          >
            {alert => (
              <>
                <RowTitle title={alert.title}>
                  {alert.serviceName}
                  <span aria-hidden="true" className="mx-1.5 text-border">·</span>
                  <span className="tabular-nums">Last seen <CheckedAt value={alert.lastSeenAt} /></span>
                </RowTitle>
                <Severity value={alert.severity} />
              </>
            )}
          </Queue>
          <Queue
            title="Recently opened incidents"
            href={incidentsHref}
            label="incidents"
            state={recent}
            empty="No incidents have been opened."
          >
            {incidentRow}
          </Queue>
        </div>

        <div className="min-w-0 space-y-6">
          <Queue
            title="Service health issues"
            href={servicesHref}
            label="services"
            state={issues}
            empty="No down or degraded services."
          >
            {service => (
              <>
                <RowTitle title={service.name}>
                  {environmentLabels[service.environment]}
                </RowTitle>
                <HealthStatusBadge status={service.status} />
              </>
            )}
          </Queue>
          <Queue
            title="Registered services"
            href={servicesHref}
            label="services"
            state={services}
            empty="No active services registered."
          >
            {service => (
              <>
                <RowTitle title={service.name}>
                  {serviceTypeLabels[service.serviceType]}
                </RowTitle>
                <span className="inline-flex items-center rounded-md border border-border bg-muted px-2 py-0.5 text-xs font-medium text-muted-surface-foreground">
                  {environmentLabels[service.environment]}
                </span>
              </>
            )}
          </Queue>
        </div>
      </div>
    </section>
  );
}

function QuickActions({ root }: { root: string }) {
  const router = useRouter();
  const actions = useIncidentActions();
  const services = root + "/services";
  return (
    <>
      <RegisterService basePath={services} variant="outline" onRecover={() => router.push(services)} />
      <ActionContext.Provider value={actions}>
        <MetadataDialog />
      </ActionContext.Provider>
    </>
  );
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

  return (
    <Overview
      root={root}
      role={role}
      actions={<QuickActions root={root} />}
      active={activeIncidents([feed(open, "incidents"), feed(investigating, "incidents"), feed(mitigated, "incidents")])}
      recent={feed(recent, "incidents")}
      alerts={feed(alerts, "alerts")}
      issues={healthIssues(feed(down, "services"), feed(degraded, "services"))}
      services={feed(services, "services")}
    />
  );
}

export function WorkspaceOverview() {
  const { enabled, scope } = useMonitoringScope();
  return enabled ? <ConnectedOverview key={scope.auth} /> : null;
}
