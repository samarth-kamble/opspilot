"use client";

import type { CSSProperties, ReactNode } from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { Bell } from "lucide-react";
import { Breadcrumb, BreadcrumbItem, BreadcrumbLink, BreadcrumbList, BreadcrumbPage, BreadcrumbSeparator } from "@/components/ui/breadcrumb";
import { Button } from "@/components/ui/button";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { incidentSections, workspaceServiceSections, workspaceSettingsSections } from "@/features/organizations/workspace-route";
import { SidebarProvider, SidebarTrigger, useSidebar } from "@/components/ui/sidebar";
import { WorkspaceSidebar } from "./workspace-sidebar";
import { WorkspaceAccountMenu } from "./workspace-account-menu";
import { WorkspacePageSearch } from "./workspace-page-search";

const sidebarWidths = { "--sidebar-width": "15rem", "--sidebar-width-icon": "3.5rem" } as CSSProperties;

type Account = { name: string; email: string };
type AccountMenuProps = {
  account: Account;
  signingOut: boolean;
  onLogout: () => void;
};

function WorkspaceHeader({ overviewHref, settingsHref, settings, pathname }: {
  overviewHref: string;
  settingsHref: string;
  settings: boolean;
  pathname: string;
}) {
  const { isMobile, open, openMobile } = useSidebar();
  const expanded = isMobile ? openMobile : open;
  const subsection = workspaceSettingsSections.find(({ section }) => pathname === settingsHref + "/" + section)?.label;
  const incidentsHref = overviewHref + "/incidents";
  const incidentDetail = pathname.startsWith(incidentsHref + "/");
  const incidentSection = pathname.slice(incidentsHref.length + 1).split("/")[1] ?? "";
  const alertsHref = overviewHref + "/alerts";
  const alerts = pathname === alertsHref || pathname.startsWith(alertsHref + "/");
  const servicesHref = overviewHref + "/services";
  const services = pathname === servicesHref || pathname.startsWith(servicesHref + "/");
  const serviceSection = pathname.slice(servicesHref.length + 1).split("/")[1];
  const serviceLabel = workspaceServiceSections.find(({ section }) => section === serviceSection)?.label ?? "Service details";
  const parent = settings && subsection ? { href: settingsHref, label: "Settings" }
    : incidentDetail ? { href: incidentsHref, label: "Incidents" }
    : alerts && pathname !== alertsHref ? { href: alertsHref, label: "Alerts" }
    : services && pathname !== servicesHref ? { href: servicesHref, label: "Services" } : null;
  const pageLabel = pathname === incidentsHref ? "Incidents"
    : incidentDetail ? incidentSections.find(item => item.section === incidentSection)?.label ?? "Incident details"
    : alerts ? (parent ? "Alert details" : "Alerts") : services ? (parent ? serviceLabel : "Services") : settings ? (subsection ?? "Settings") : "Overview";
  return (
    <header className="grid h-14 shrink-0 grid-cols-[minmax(0,1fr)_auto_auto] items-center gap-3 border-b border-border bg-background px-4 sm:grid-cols-[minmax(0,1fr)_minmax(12rem,24rem)_minmax(2.25rem,1fr)] sm:px-6 lg:px-8">
      <div className="flex min-w-0 items-center gap-3">
        <SidebarTrigger
          aria-label={expanded ? "Collapse workspace sidebar" : "Expand workspace sidebar"}
          aria-expanded={expanded}
          className="size-9 shrink-0 rounded-md bg-secondary text-foreground hover:bg-accent [&_svg]:size-5"
        />
        <Breadcrumb className="min-w-0">
          <BreadcrumbList className="flex-nowrap gap-2 text-sm">
            {parent && (
              <>
                <BreadcrumbItem className="hidden shrink-0 sm:inline-flex">
                  <BreadcrumbLink render={<Link href={parent.href} />}>{parent.label}</BreadcrumbLink>
                </BreadcrumbItem>
                <BreadcrumbSeparator className="hidden shrink-0 sm:list-item" />
              </>
            )}
            <BreadcrumbItem className="min-w-0"><BreadcrumbPage className="truncate font-medium">{pageLabel}</BreadcrumbPage></BreadcrumbItem>
          </BreadcrumbList>
        </Breadcrumb>
      </div>
      <WorkspacePageSearch overviewHref={overviewHref} settingsHref={settingsHref} />
      <Tooltip>
        <TooltipTrigger render={
          <Button type="button" variant="outline" aria-label="Notifications" aria-disabled="true"
            className="size-9 cursor-default justify-self-end text-muted-foreground" />
        }>
          <Bell aria-hidden="true" className="size-4" />
        </TooltipTrigger>
        <TooltipContent side="bottom">Notifications aren’t available yet</TooltipContent>
      </Tooltip>
    </header>
  );
}

export function WorkspaceShell({ children, overviewHref, defaultOpen, switcher, ...accountMenu }: AccountMenuProps & {
  children: ReactNode;
  overviewHref: string;
  defaultOpen: boolean;
  switcher: ReactNode;
}) {
  const pathname = usePathname();
  const settingsHref = overviewHref + "/settings";
  const settings = pathname === settingsHref || pathname.startsWith(settingsHref + "/");
  return (
    <SidebarProvider defaultOpen={defaultOpen} style={sidebarWidths} className="h-dvh min-h-0 overflow-hidden">
      <a href="#workspace-main" className="sr-only focus:not-sr-only focus:absolute focus:top-2 focus:left-2 focus:z-50 focus:rounded-md focus:bg-background focus:px-3 focus:py-2">
        Skip to content
      </a>
      <WorkspaceSidebar
        overviewHref={overviewHref}
        switcher={switcher}
        footer={<WorkspaceAccountMenu settingsHref={settingsHref} {...accountMenu} />}
      />
      <div className="flex min-w-0 flex-1 flex-col bg-background">
        <WorkspaceHeader overviewHref={overviewHref} settingsHref={settingsHref} settings={settings} pathname={pathname} />
        <main id="workspace-main" tabIndex={-1} className="min-h-0 flex-1 overflow-auto overscroll-contain">
          <div className="w-full px-4 py-6 sm:px-6 lg:px-8 lg:py-8">
            {children}
          </div>
        </main>
      </div>
    </SidebarProvider>
  );
}
