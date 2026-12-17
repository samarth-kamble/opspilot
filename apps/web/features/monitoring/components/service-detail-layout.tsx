"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import type { SettingsData } from "@/components/layouts/settings/settings-controls";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath, workspaceServiceSections } from "@/features/organizations/workspace-route";
import { cn } from "@/lib/utils";
import { environmentLabels, monitoringPermissions } from "../presentation";
import type { HealthConfiguration, Service, ServiceHealth } from "../types/contracts";
import { HealthStatusBadge } from "./health-status";
import { MonitoringControls, useServiceActions } from "./service-settings";
import { queryView, ServiceDetailsContext, useServiceDetails } from "../hooks/use-monitoring";
import { SettingsList } from "@/components/layouts/settings/settings-controls";
import type { MonitoringAction } from "./service-settings";

export function ServiceDetailHeader({ detailsHref, pathname, service, health, configuration, canManage, onAction }: {
  detailsHref: string;
  pathname: string;
  service: SettingsData<Service>;
  health: SettingsData<ServiceHealth>;
  configuration: SettingsData<HealthConfiguration | null>;
  canManage: boolean;
  onAction?: MonitoringAction;
}) {
  const details = service.status === "ready" ? service.data : undefined;
  return (
    <header className="space-y-4 border-b border-border">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
          <h1 className="text-2xl font-semibold tracking-tight break-all sm:text-3xl">{details?.name ?? "Service details"}</h1>
          {health.status === "ready" && <HealthStatusBadge status={health.data.status} />}
          {details && <span className="text-sm text-muted-foreground">{environmentLabels[details.environment]}</span>}
          {details && !details.active && <span className="text-sm text-muted-foreground">Inactive</span>}
        </div>
        {canManage && details?.active && pathname !== detailsHref + "/settings" &&
          <MonitoringControls configuration={configuration} health={health} active onAction={onAction} />}
      </div>
      <nav aria-label="Service sections" className="flex flex-wrap items-center gap-x-4 gap-y-1">
        {workspaceServiceSections.map(({ section, label }) => {
          const href = section ? detailsHref + "/" + section : detailsHref;
          const current = pathname === href;
          return (
            <Link key={section} href={href} aria-current={current ? "page" : undefined}
              className={cn("inline-flex min-h-10 items-center border-b-2 px-1 text-sm font-medium outline-none hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset",
                current ? "border-primary text-foreground" : "border-transparent text-muted-foreground")}>
              {label}
            </Link>
          );
        })}
      </nav>
    </header>
  );
}

export function ServiceDetailLayout({ serviceId, children }: { serviceId: string; children: ReactNode }) {
  const pathname = usePathname();
  const { slug, role } = useWorkspace();
  const detailsHref = workspacePath(slug) + "/services/" + encodeURIComponent(serviceId);
  const detail = useServiceDetails(serviceId);
  const action = useServiceActions(serviceId);
  const service = queryView(detail.serviceQuery);
  return (
    <ServiceDetailsContext.Provider value={detail}>
      <div className="min-w-0 space-y-6">
        <ServiceDetailHeader detailsHref={detailsHref} pathname={pathname} service={service}
          health={detail.available ? queryView(detail.health) : { status: "unavailable" }}
          configuration={queryView(detail.configuration)} canManage={monitoringPermissions(role).manage}
          onAction={detail.available ? action : undefined} />
        <SettingsList state={service} label="service">{() => children}</SettingsList>
      </div>
    </ServiceDetailsContext.Provider>
  );
}
