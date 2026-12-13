"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import { Button } from "@/components/ui/button";
import { settingsFieldHeights } from "./settings-dialog";

type SettingsLink = { label: string; href: string };

export function SettingsLayout({ title, groups, children }: {
  title: string;
  groups: readonly { label: string; links: readonly SettingsLink[] }[];
  children: ReactNode;
}) {
  const pathname = usePathname();
  return (
    <div className="min-w-0">
      <h1 className="text-2xl font-semibold tracking-tight sm:text-3xl">{title}</h1>
      <div className="mt-5 flex flex-wrap gap-x-8 gap-y-4 border-b border-border pb-5">
        {groups.map(({ label, links }) => (
          <nav key={label} aria-label={label} className="flex flex-wrap gap-1.5">
            {links.map(({ label, href }) => {
              const current = pathname === href;
              return (
                <Button key={href} variant={current ? "default" : "secondary"} nativeButton={false}
                  className="h-10 px-3 sm:px-4"
                  render={<Link href={href} aria-current={current ? "page" : undefined} />}>
                  {label}
                </Button>
              );
            })}
          </nav>
        ))}
      </div>
      <div className={"min-w-0 pt-6 [&_[data-slot=button]]:min-h-10 " + settingsFieldHeights}>{children}</div>
    </div>
  );
}
