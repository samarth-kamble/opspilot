"use client";

import Link from "next/link";
import { ChevronDown, LogOut, Palette, Settings } from "lucide-react";
import { Avatar, AvatarFallback } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu, DropdownMenuContent, DropdownMenuGroup, DropdownMenuItem,
  DropdownMenuLabel, DropdownMenuSeparator, DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { useSidebar } from "@/components/ui/sidebar";

export function WorkspaceAccountMenu({ account, signingOut, onLogout, settingsHref }: {
  account: { name: string; email: string };
  signingOut: boolean;
  onLogout: () => void;
  settingsHref: string;
}) {
  const { setOpenMobile } = useSidebar();
  const initial = Array.from(account.name.trim() || account.email)[0]?.toUpperCase();
  return (
    <DropdownMenu>
      <DropdownMenuTrigger render={<Button variant="ghost" className="h-10 w-full justify-start gap-2 px-2 group-data-[collapsible=icon]:size-8 group-data-[collapsible=icon]:justify-center group-data-[collapsible=icon]:px-0" aria-label="Account menu" />}>
        <Avatar size="sm" aria-hidden="true"><AvatarFallback>{initial}</AvatarFallback></Avatar>
        <span className="min-w-0 flex-1 truncate text-left group-data-[collapsible=icon]:hidden">{account.name}</span>
        <ChevronDown className="size-4 shrink-0 text-muted-foreground group-data-[collapsible=icon]:hidden" aria-hidden="true" />
      </DropdownMenuTrigger>
      <DropdownMenuContent side="top" align="start" sideOffset={8} className="w-64 max-w-[calc(100vw-2rem)] p-1.5">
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
        <DropdownMenuItem className="min-h-10 gap-3 px-3" render={<Link href={settingsHref + "/account"} onNavigate={() => setOpenMobile(false)} />} nativeButton={false}>
          <Settings aria-hidden="true" /> Account settings
        </DropdownMenuItem>
        <DropdownMenuItem className="min-h-10 gap-3 px-3" render={<Link href={settingsHref + "/account#account-theme-heading"} onNavigate={() => setOpenMobile(false)} />} nativeButton={false}>
          <Palette aria-hidden="true" /> Appearance
        </DropdownMenuItem>
        <DropdownMenuSeparator className="mx-1 my-1.5" />
        <DropdownMenuItem className="min-h-10 gap-3 px-3" disabled={signingOut} onClick={onLogout}>
          <LogOut aria-hidden="true" /> {signingOut ? "Signing out…" : "Log out"}
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}
