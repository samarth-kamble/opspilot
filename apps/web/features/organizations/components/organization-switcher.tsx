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
        render={<Button variant="ghost" className="min-w-0 gap-1.5 px-1.5 sm:px-2" />}
        aria-label={`Switch workspace, current workspace ${current.name}`}
        disabled={switching}
      >
        <Avatar size="sm" aria-hidden="true" className="hidden sm:flex">
          {current.logo && <AvatarImage src={current.logo} alt="" referrerPolicy="no-referrer" />}
          <AvatarFallback>{Array.from(current.name)[0]?.toUpperCase()}</AvatarFallback>
        </Avatar>
        <span className="truncate">{current.name}</span>
        <ChevronsUpDown aria-hidden="true" className="size-4 shrink-0 text-muted-foreground" />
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
