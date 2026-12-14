"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import type { LucideIcon } from "lucide-react";
import { Button } from "@/components/ui/button";
import { settingsFieldHeights } from "./settings-dialog";

export type SettingsLink = { label: string; href: string; icon: LucideIcon };

export function SettingsLayout({ title, groups, children }: {
  title: string;
  groups: readonly { label: string; links: readonly SettingsLink[] }[];
  children: ReactNode;
}) {
  const pathname = usePathname();
  return (
    <div className="min-w-0">
      <h1 className="text-2xl font-semibold tracking-tight sm:text-3xl">{title}</h1>
      <div className="mt-6 flex flex-wrap gap-x-8 gap-y-4 border-b border-border pb-5">
        {groups.map(({ label, links }) => (
          <nav key={label} aria-label={label} className="min-w-0 space-y-2">
            <p className="text-xs font-medium text-muted-foreground" aria-hidden="true">{label}</p>
            <div className="flex w-fit max-w-full flex-wrap gap-1 rounded-lg border border-border bg-muted/60 p-1">
              {links.map(({ label, href, icon: Icon }) => {
                const current = pathname === href;
                return (
                  <Button key={href} variant="ghost" nativeButton={false}
                    className="h-10 gap-2 border border-transparent px-2.5 text-muted-foreground sm:px-3 aria-[current=page]:border-border aria-[current=page]:bg-background aria-[current=page]:text-foreground aria-[current=page]:shadow-xs"
                    render={<Link href={href} aria-current={current ? "page" : undefined} />}>
                    <Icon aria-hidden="true" />
                    {label}
                  </Button>
                );
              })}
            </div>
          </nav>
        ))}
      </div>
      <div className={"min-w-0 pt-6 [&_[data-slot=button]]:min-h-10 " + settingsFieldHeights}>{children}</div>
    </div>
  );
}
