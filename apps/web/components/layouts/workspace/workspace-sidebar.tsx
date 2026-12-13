"use client";

import Link from "next/link";
import type { ReactNode } from "react";
import { usePathname } from "next/navigation";
import { Logo } from "@/components/brand/logo";
import {
  Sidebar, SidebarContent, SidebarGroup, SidebarGroupLabel, SidebarHeader,
  SidebarMenu, SidebarMenuButton, SidebarMenuItem, SidebarTrigger, useSidebar,
} from "@/components/ui/sidebar";
import { workspaceNavigation } from "./navigation";

export function WorkspaceSidebar({ overviewHref, switcher }: { overviewHref: string; switcher: ReactNode }) {
  const pathname = usePathname();
  const { open, setOpenMobile } = useSidebar();

  return (
    <Sidebar collapsible="icon" className="h-dvh border-sidebar-border">
      <SidebarHeader className="shrink-0 gap-3 border-b border-sidebar-border px-3 pt-0 pb-3 group-data-[collapsible=icon]:px-2">
        <div className="flex h-14 items-center justify-between gap-2 px-1 group-data-[collapsible=icon]:h-auto group-data-[collapsible=icon]:flex-col group-data-[collapsible=icon]:px-0 group-data-[collapsible=icon]:pt-3">
          <Logo
            href={overviewHref}
            className="rounded-md focus-visible:ring-2 focus-visible:ring-sidebar-ring group-data-[collapsible=icon]:[&>span]:hidden"
            onNavigate={() => setOpenMobile(false)}
          />
          <SidebarTrigger
            aria-label={open ? "Collapse sidebar" : "Expand sidebar"} aria-expanded={open}
            className="hidden shrink-0 text-muted-foreground md:inline-flex"
          />
          <SidebarTrigger aria-label="Close navigation" className="md:hidden" />
        </div>
        {switcher}
      </SidebarHeader>
      <SidebarContent className="group-data-[collapsible=icon]:overflow-y-auto">
        <nav aria-label="Workspace navigation" className="space-y-2 px-1 py-3 group-data-[collapsible=icon]:px-0">
          {workspaceNavigation.map((group) => (
            <SidebarGroup key={group.label} className="group-data-[collapsible=icon]:items-center">
              <SidebarGroupLabel className="h-7 text-[11px] font-semibold tracking-wide text-muted-foreground group-data-[collapsible=icon]:sr-only">{group.label}</SidebarGroupLabel>
              <SidebarMenu className="gap-0.5 group-data-[collapsible=icon]:items-center">
                {group.items.map(({ label, icon: Icon, route }) => {
                  const href = route === "settings" ? `${overviewHref}/settings` : overviewHref;
                  const active = pathname === href || (route === "settings" && pathname.startsWith(href + "/"));
                  return (
                  <SidebarMenuItem key={label} title={route ? undefined : `${label} is not available yet`}>
                    {route ? (
                      <SidebarMenuButton
                        render={<Link href={href} onNavigate={() => setOpenMobile(false)} />}
                        isActive={active}
                        aria-current={active ? pathname === href ? "page" : "location" : undefined}
                        aria-label={label}
                        tooltip={label}
                        className="relative h-9 gap-3 pl-3 data-active:bg-sidebar-accent data-active:text-sidebar-accent-foreground data-active:before:absolute data-active:before:inset-y-2 data-active:before:left-0 data-active:before:w-0.5 data-active:before:rounded-full data-active:before:bg-primary data-active:[&>svg]:text-primary"
                      >
                        <Icon aria-hidden="true" /><span>{label}</span>
                      </SidebarMenuButton>
                    ) : (
                      <SidebarMenuButton
                        disabled
                        aria-label={`${label}, unavailable`}
                        className="h-9 gap-3 pl-3 text-muted-foreground disabled:opacity-100"
                      >
                        <Icon aria-hidden="true" /><span>{label}</span>
                      </SidebarMenuButton>
                    )}
                  </SidebarMenuItem>
                  );
                })}
              </SidebarMenu>
            </SidebarGroup>
          ))}
        </nav>
      </SidebarContent>
    </Sidebar>
  );
}
