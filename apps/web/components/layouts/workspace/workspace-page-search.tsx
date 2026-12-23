"use client";

import { useEffect, useRef, useState } from "react";
import { ArrowRight, Search } from "lucide-react";
import { useRouter } from "next/navigation";
import { Button } from "@/components/ui/button";
import { Command, CommandEmpty, CommandInput, CommandItem, CommandList, CommandShortcut } from "@/components/ui/command";
import { Dialog, DialogContent, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { managedRoles } from "@/features/organizations/components/settings/permissions";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspaceSettingsSections } from "@/features/organizations/workspace-route";

export function WorkspacePageSearch({ overviewHref, settingsHref }: { overviewHref: string; settingsHref: string }) {
  const [open, setOpen] = useState(false);
  const input = useRef<HTMLInputElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const router = useRouter();
  const { role } = useWorkspace();
  const pages = [
    { label: "Overview", href: overviewHref },
    { label: "Services", href: overviewHref + "/services" },
    { label: "Incidents", href: overviewHref + "/incidents" },
    { label: "Alerts", href: overviewHref + "/alerts" },
    { label: "Settings", href: settingsHref },
    ...workspaceSettingsSections
      .filter(({ section }) => section !== "invitations" || managedRoles(role).length > 0)
      .map(({ label, section }) => ({ label, href: `${settingsHref}/${section}` })),
  ];

  useEffect(() => {
    function openSearch(event: KeyboardEvent) {
      if (event.defaultPrevented || event.isComposing || event.repeat || event.altKey || event.shiftKey ||
          !(event.metaKey || event.ctrlKey) || event.key.toLowerCase() !== "k" ||
          (event.target instanceof Element && event.target.closest('[role="dialog"], [role="alertdialog"]'))) return;
      event.preventDefault();
      setOpen(true);
    }

    window.addEventListener("keydown", openSearch);
    return () => window.removeEventListener("keydown", openSearch);
  }, []);

  return (
    <Dialog open={open} onOpenChange={setOpen}>
      <DialogTrigger render={
        <Button
          ref={trigger}
          variant="outline"
          aria-label="Search workspace pages"
          aria-keyshortcuts="Control+K Meta+K"
          className="size-9 text-muted-foreground sm:h-9 sm:w-full sm:justify-start sm:gap-2 sm:px-3 sm:font-normal"
        />
      }>
        <Search aria-hidden="true" className="size-4 shrink-0" />
        <span className="hidden truncate sm:block">Find a page</span>
        <kbd aria-hidden="true" className="ml-auto hidden shrink-0 rounded-sm border border-border bg-muted px-1.5 font-sans text-xs lg:inline">⌘K / Ctrl K</kbd>
      </DialogTrigger>
      <DialogContent
        initialFocus={input}
        finalFocus={trigger}
        className="top-[max(1rem,env(safe-area-inset-top))] max-h-[calc(100dvh-2rem)] translate-y-0 grid-rows-[auto_minmax(0,1fr)] gap-1 overflow-hidden p-3 sm:top-1/2 sm:max-w-md sm:-translate-y-1/2 [&>[data-slot=dialog-close]]:size-10"
      >
        <DialogTitle className="flex min-h-8 items-center pr-10 pl-1">Find a page</DialogTitle>
        <Command label="Workspace pages" className="min-h-0">
          <CommandInput ref={input} placeholder="Search by name…" />
          <CommandList className="min-h-0 overscroll-contain">
            <CommandEmpty>No matching pages.</CommandEmpty>
            {pages.map(({ label, href }) => (
              <CommandItem key={href} value={label} className="min-h-11 gap-3 px-3 sm:min-h-9"
                onSelect={() => { setOpen(false); router.push(href); }}>
                <span className="flex-1">{label}</span>
                <CommandShortcut aria-hidden="true"><ArrowRight /></CommandShortcut>
              </CommandItem>
            ))}
          </CommandList>
        </Command>
      </DialogContent>
    </Dialog>
  );
}
