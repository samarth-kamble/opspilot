"use client";

import { useEffect, useRef, useSyncExternalStore, type ReactNode } from "react";
import Link from "next/link";
import { Menu, Monitor, Moon, Sun } from "lucide-react";
import { useTheme } from "next-themes";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu, DropdownMenuContent, DropdownMenuRadioGroup, DropdownMenuRadioItem, DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Sheet, SheetClose, SheetContent, SheetHeader, SheetTitle, SheetTrigger } from "@/components/ui/sheet";
import { repositoryUrl, sectionLinks } from "./navigation";

const themes = [
  { value: "light", label: "Light", icon: Sun },
  { value: "dark", label: "Dark", icon: Moon },
  { value: "system", label: "System", icon: Monitor },
];

const subscribe = () => () => {};

export function LandingThemeControl() {
  const { theme, setTheme } = useTheme();
  const mounted = useSyncExternalStore(subscribe, () => true, () => false);
  return (
    <DropdownMenu>
      <DropdownMenuTrigger render={<Button variant="ghost" size="icon" aria-label="Color theme" />}>
        <Sun aria-hidden="true" className="dark:hidden" />
        <Moon aria-hidden="true" className="hidden dark:block" />
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end">
        <DropdownMenuRadioGroup aria-label="Color theme" value={mounted ? theme ?? "system" : ""} onValueChange={setTheme}>
          {themes.map(({ value, label, icon: Icon }) => (
            <DropdownMenuRadioItem key={value} value={value}>
              <Icon aria-hidden="true" /> {label}
            </DropdownMenuRadioItem>
          ))}
        </DropdownMenuRadioGroup>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

export function MobileNavigation() {
  return (
    <Sheet>
      <SheetTrigger render={<Button variant="outline" size="icon" aria-label="Open navigation" />}>
        <Menu aria-hidden="true" />
      </SheetTrigger>
      <SheetContent className="motion-reduce:transition-none">
        <SheetHeader><SheetTitle>Navigate OpsPilot</SheetTitle></SheetHeader>
        <nav aria-label="Mobile navigation" className="grid gap-1 px-4">
          {sectionLinks.map(({ href, label }) => (
            <SheetClose key={href} render={<Button variant="ghost" className="justify-start" nativeButton={false} render={<a href={href} />} />}>
              {label}
            </SheetClose>
          ))}
          <a href={repositoryUrl} className="px-3 py-2 font-medium hover:underline">GitHub</a>
          <Link href="/login" className="px-3 py-2 font-medium hover:underline">Sign in</Link>
          <Button className="mt-2" nativeButton={false} render={<Link href="/register" />}>Get started</Button>
        </nav>
      </SheetContent>
    </Sheet>
  );
}

/** Pause decorative motion outside the viewport. Server-rendered content stays visible. */
export function MotionScope({ children, className }: { children: ReactNode; className?: string }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const element = ref.current;
    if (!element || typeof IntersectionObserver === "undefined" ||
        window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const observer = new IntersectionObserver(([entry]) => {
      if (entry.isIntersecting) element.setAttribute("data-motion-started", "");
      element.toggleAttribute("data-in-view", entry.isIntersecting);
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, []);
  return <div ref={ref} className={className} data-motion-scope="">{children}</div>;
}
