"use client";

import Link from "next/link";
import { ChevronsUpDown, Plus } from "lucide-react";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuRadioGroup,
  DropdownMenuRadioItem, DropdownMenuSeparator, DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import type { Organization } from "../types/contracts";

export function OrganizationSwitcher({ current, organizations, switching, onSelect }: {
  current: Organization;
  organizations: Organization[];
  switching: boolean;
  onSelect: (id: string) => void;
}) {
  return (
    <DropdownMenu>
      <DropdownMenuTrigger
        render={<Button variant="outline" className="h-12 w-full justify-start gap-2 border-sidebar-border bg-background px-2 group-data-[collapsible=icon]:h-10 group-data-[collapsible=icon]:justify-center group-data-[collapsible=icon]:px-0" />}
        aria-label={`Switch workspace, current workspace ${current.name}`}
        disabled={switching}
      >
        <Avatar aria-hidden="true" className="rounded-md after:rounded-md group-data-[collapsible=icon]:size-7">
          {current.logo && <AvatarImage className="rounded-md" src={current.logo} alt="" referrerPolicy="no-referrer" />}
          <AvatarFallback className="rounded-md bg-primary text-primary-foreground">{Array.from(current.name)[0]?.toUpperCase()}</AvatarFallback>
        </Avatar>
        <span className="min-w-0 flex-1 truncate text-left group-data-[collapsible=icon]:hidden">{current.name}</span>
        <ChevronsUpDown aria-hidden="true" className="size-4 shrink-0 text-muted-foreground group-data-[collapsible=icon]:hidden" />
      </DropdownMenuTrigger>
      <DropdownMenuContent className="w-56 max-w-[calc(100vw-2rem)]">
        <DropdownMenuRadioGroup value={current.id} onValueChange={onSelect}>
          {organizations.map((organization) => (
            <DropdownMenuRadioItem key={organization.id} value={organization.id} className="min-h-8">
              <span className="truncate">{organization.name}</span>
            </DropdownMenuRadioItem>
          ))}
        </DropdownMenuRadioGroup>
        <DropdownMenuSeparator />
        <DropdownMenuItem render={<Link href="/onboarding" />} nativeButton={false} className="min-h-8">
          <Plus aria-hidden="true" /> Create workspace
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}
