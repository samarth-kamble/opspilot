"use client";

import type { CSSProperties, ReactNode } from "react";
import { LogOut } from "lucide-react";
import { ThemeToggle } from "@/components/shared/theme-toggle";
import { Avatar, AvatarFallback } from "@/components/ui/avatar";
import { Breadcrumb, BreadcrumbItem, BreadcrumbList, BreadcrumbPage, BreadcrumbSeparator } from "@/components/ui/breadcrumb";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu, DropdownMenuContent, DropdownMenuGroup, DropdownMenuItem,
  DropdownMenuLabel, DropdownMenuSeparator, DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { SidebarProvider, SidebarTrigger, useSidebar } from "@/components/ui/sidebar";
import { WorkspaceSidebar } from "./workspace-sidebar";

const sidebarWidths = { "--sidebar-width": "15rem", "--sidebar-width-icon": "3.5rem" } as CSSProperties;

type Account = { name: string; email: string };
type HeaderProps = {
  switcher: ReactNode;
  account: Account;
  signingOut: boolean;
  onLogout: () => void;
};

function WorkspaceHeader({ switcher, account, signingOut, onLogout }: HeaderProps) {
  const { isMobile, open, openMobile } = useSidebar();
  const initial = Array.from(account.name.trim() || account.email)[0]?.toUpperCase();
  return (
    <header className="flex h-14 shrink-0 items-center justify-between gap-2 border-b border-border px-3 sm:px-5">
      <div className="flex min-w-0 items-center gap-2">
        <SidebarTrigger aria-expanded={isMobile ? openMobile : open} className="shrink-0" />
        <Breadcrumb className="min-w-0 border-l border-border pl-2 sm:pl-3">
          <BreadcrumbList className="flex-nowrap">
            <BreadcrumbItem className="min-w-0">{switcher}</BreadcrumbItem>
            <BreadcrumbSeparator className="shrink-0" />
            <BreadcrumbItem className="shrink-0"><BreadcrumbPage>Overview</BreadcrumbPage></BreadcrumbItem>
          </BreadcrumbList>
        </Breadcrumb>
      </div>
      <div className="flex shrink-0 items-center gap-1 sm:gap-2">
        <ThemeToggle />
        <DropdownMenu>
          <DropdownMenuTrigger render={<Button variant="ghost" size="icon" aria-label="Account menu" />}>
            <Avatar size="sm" aria-hidden="true"><AvatarFallback>{initial}</AvatarFallback></Avatar>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" className="w-56 max-w-[calc(100vw-2rem)]">
            <DropdownMenuGroup>
              <DropdownMenuLabel className="space-y-0.5">
                <span className="block truncate text-sm text-foreground">{account.name}</span>
                <span className="block truncate font-normal">{account.email}</span>
              </DropdownMenuLabel>
            </DropdownMenuGroup>
            <DropdownMenuSeparator />
            <DropdownMenuItem disabled={signingOut} onClick={onLogout}>
              <LogOut aria-hidden="true" /> {signingOut ? "Signing out…" : "Log out"}
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
    </header>
  );
}

export function WorkspaceShell({ children, overviewHref, defaultOpen, ...header }: HeaderProps & {
  children: ReactNode;
  overviewHref: string;
  defaultOpen: boolean;
}) {
  return (
    <SidebarProvider defaultOpen={defaultOpen} style={sidebarWidths} className="h-dvh min-h-0 overflow-hidden">
      <a href="#workspace-main" className="sr-only focus:not-sr-only focus:absolute focus:top-2 focus:left-2 focus:z-50 focus:rounded-md focus:bg-background focus:px-3 focus:py-2">
        Skip to content
      </a>
      <WorkspaceSidebar overviewHref={overviewHref} />
      <div className="flex min-w-0 flex-1 flex-col bg-background">
        <WorkspaceHeader {...header} />
        <main id="workspace-main" tabIndex={-1} className="min-h-0 flex-1 overflow-auto overscroll-contain">
          <div className="mx-auto w-full max-w-5xl px-4 py-8 sm:px-8">{children}</div>
        </main>
      </div>
    </SidebarProvider>
  );
}
