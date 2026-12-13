"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { Logo } from "@/components/brand/logo";
import {
  Sidebar, SidebarContent, SidebarGroup, SidebarGroupLabel, SidebarHeader,
  SidebarMenu, SidebarMenuButton, SidebarMenuItem, SidebarTrigger, useSidebar,
} from "@/components/ui/sidebar";
import { workspaceNavigation } from "./navigation";

export function WorkspaceSidebar({ overviewHref }: { overviewHref: string }) {
  const pathname = usePathname();
  const { setOpenMobile } = useSidebar();

  return (
    <Sidebar collapsible="icon" className="h-dvh border-sidebar-border">
      <SidebarHeader className="h-14 shrink-0 flex-row items-center justify-between border-b border-sidebar-border px-4 py-0 group-data-[collapsible=icon]:justify-center group-data-[collapsible=icon]:px-0">
        <Logo
          href={overviewHref}
          className="rounded-md focus-visible:ring-2 focus-visible:ring-sidebar-ring group-data-[collapsible=icon]:[&>span]:hidden"
          onNavigate={() => setOpenMobile(false)}
        />
        <SidebarTrigger aria-label="Close navigation" className="md:hidden" />
      </SidebarHeader>
      <SidebarContent className="group-data-[collapsible=icon]:overflow-y-auto">
        <nav aria-label="Workspace navigation" className="py-2">
          {workspaceNavigation.map((group) => (
            <SidebarGroup key={group.label} className="group-data-[collapsible=icon]:items-center">
              <SidebarGroupLabel className="group-data-[collapsible=icon]:sr-only">{group.label}</SidebarGroupLabel>
              <SidebarMenu className="gap-0.5 group-data-[collapsible=icon]:items-center">
                {group.items.map(({ label, icon: Icon, route }) => (
                  <SidebarMenuItem key={label} title={route ? undefined : `${label} is not available yet`}>
                    {route ? (
                      <SidebarMenuButton
                        render={<Link href={overviewHref} onNavigate={() => setOpenMobile(false)} />}
                        isActive={pathname === overviewHref}
                        aria-current={pathname === overviewHref ? "page" : undefined}
                        aria-label={label}
                        tooltip={label}
                        className="data-active:[&>svg]:text-primary"
                      >
                        <Icon aria-hidden="true" /><span>{label}</span>
                      </SidebarMenuButton>
                    ) : (
                      <SidebarMenuButton
                        disabled
                        aria-label={`${label}, unavailable`}
                        className="text-muted-foreground disabled:opacity-100"
                      >
                        <Icon aria-hidden="true" /><span>{label}</span>
                      </SidebarMenuButton>
                    )}
                  </SidebarMenuItem>
                ))}
              </SidebarMenu>
            </SidebarGroup>
          ))}
        </nav>
      </SidebarContent>
    </Sidebar>
  );
}
