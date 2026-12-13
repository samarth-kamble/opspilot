"use client";

import type { CSSProperties, ReactNode } from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { ChevronDown, LayoutDashboard, LogOut, Palette, Settings } from "lucide-react";
import { Avatar, AvatarFallback } from "@/components/ui/avatar";
import { Breadcrumb, BreadcrumbItem, BreadcrumbLink, BreadcrumbList, BreadcrumbPage, BreadcrumbSeparator } from "@/components/ui/breadcrumb";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu, DropdownMenuContent, DropdownMenuGroup, DropdownMenuItem,
  DropdownMenuLabel, DropdownMenuSeparator, DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { workspaceSettingsSections } from "@/features/organizations/workspace-route";
import { SidebarProvider, SidebarTrigger, useSidebar } from "@/components/ui/sidebar";
import { WorkspaceSidebar } from "./workspace-sidebar";
import { ColorThemeSwitch } from "@/components/shared/color-theme-switch";

const sidebarWidths = { "--sidebar-width": "15rem", "--sidebar-width-icon": "3.5rem" } as CSSProperties;

type Account = { name: string; email: string };
type HeaderProps = {
  account: Account;
  signingOut: boolean;
  onLogout: () => void;
};

function WorkspaceHeader({ account, signingOut, onLogout, settingsHref, settings, pathname }: HeaderProps & {
  settingsHref: string;
  settings: boolean;
  pathname: string;
}) {
  const { openMobile } = useSidebar();
  const subsection = workspaceSettingsSections.find(({ section }) => pathname === settingsHref + "/" + section)?.label;
  const initial = Array.from(account.name.trim() || account.email)[0]?.toUpperCase();
  return (
    <header className="flex h-14 shrink-0 items-center justify-between gap-3 border-b border-border bg-card px-4 sm:px-6 lg:px-8">
      <div className="flex min-w-0 items-center gap-3">
        <SidebarTrigger aria-label="Open workspace navigation" aria-expanded={openMobile} className="size-10 shrink-0 md:hidden" />
        <div className="hidden size-8 shrink-0 items-center justify-center rounded-md border border-border bg-background text-muted-foreground sm:flex">
          {settings ? <Settings className="size-4" aria-hidden="true" /> : <LayoutDashboard className="size-4" aria-hidden="true" />}
        </div>
        <Breadcrumb className="min-w-0">
          <BreadcrumbList className="flex-nowrap gap-2">
            {settings && subsection ? (
              <>
                <BreadcrumbItem className="hidden shrink-0 sm:inline-flex">
                  <BreadcrumbLink render={<Link href={settingsHref} />}>Settings</BreadcrumbLink>
                </BreadcrumbItem>
                <BreadcrumbSeparator className="hidden shrink-0 sm:list-item" />
                <BreadcrumbItem className="shrink-0"><BreadcrumbPage>{subsection}</BreadcrumbPage></BreadcrumbItem>
              </>
            ) : <BreadcrumbItem className="shrink-0"><BreadcrumbPage>{settings ? "Settings" : "Overview"}</BreadcrumbPage></BreadcrumbItem>}
          </BreadcrumbList>
        </Breadcrumb>
      </div>
      <div className="flex shrink-0 items-center gap-2 sm:gap-3">
        <ColorThemeSwitch />
        <div className="h-5 border-l border-border" aria-hidden="true" />
        <DropdownMenu>
          <DropdownMenuTrigger render={<Button variant="ghost" className="h-10 min-w-10 gap-2 px-2" aria-label="Account menu" />}>
            <Avatar size="sm" aria-hidden="true"><AvatarFallback>{initial}</AvatarFallback></Avatar>
            <span className="hidden max-w-32 truncate lg:block">{account.name}</span>
            <ChevronDown className="hidden size-4 text-muted-foreground lg:block" aria-hidden="true" />
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" sideOffset={8} className="w-64 max-w-[calc(100vw-2rem)] p-1.5">
            <DropdownMenuGroup>
              <DropdownMenuLabel className="flex items-center gap-3 px-3 py-2.5">
                <Avatar aria-hidden="true"><AvatarFallback>{initial}</AvatarFallback></Avatar>
                <span className="min-w-0">
                  <span className="block truncate text-sm font-medium text-foreground">{account.name}</span>
                  <span className="block truncate text-xs font-normal text-muted-foreground">{account.email}</span>
                </span>
              </DropdownMenuLabel>
            </DropdownMenuGroup>
            <DropdownMenuSeparator className="mx-1 my-1.5" />
            <DropdownMenuItem className="min-h-10 gap-3 px-3" render={<Link href={settingsHref + "/account"} />} nativeButton={false}>
              <Settings aria-hidden="true" /> Account settings
            </DropdownMenuItem>
            <DropdownMenuItem className="min-h-10 gap-3 px-3" render={<Link href={settingsHref + "/appearance"} />} nativeButton={false}>
              <Palette aria-hidden="true" /> Appearance
            </DropdownMenuItem>
            <DropdownMenuSeparator className="mx-1 my-1.5" />
            <DropdownMenuItem className="min-h-10 gap-3 px-3" disabled={signingOut} onClick={onLogout}>
              <LogOut aria-hidden="true" /> {signingOut ? "Signing out…" : "Log out"}
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
    </header>
  );
}

export function WorkspaceShell({ children, overviewHref, defaultOpen, switcher, ...header }: HeaderProps & {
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
      <WorkspaceSidebar overviewHref={overviewHref} switcher={switcher} />
      <div className="flex min-w-0 flex-1 flex-col bg-background">
        <WorkspaceHeader settingsHref={settingsHref} settings={settings} pathname={pathname} {...header} />
        <main id="workspace-main" tabIndex={-1} className="min-h-0 flex-1 overflow-auto overscroll-contain">
          <div className="w-full px-4 py-6 sm:px-6 lg:px-8 lg:py-8">
            {children}
          </div>
        </main>
      </div>
    </SidebarProvider>
  );
}
