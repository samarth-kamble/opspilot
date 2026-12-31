"use client";

import { useEffect, useRef, type ReactNode } from "react";
import Link from "next/link";
import { Menu, Moon, Sun } from "lucide-react";
import { useTheme } from "next-themes";
import { Button } from "@/components/ui/button";
import { Sheet, SheetClose, SheetContent, SheetHeader, SheetTitle, SheetTrigger } from "@/components/ui/sheet";
import { repositoryUrl, sectionLinks } from "./navigation";

export function LandingThemeControl() {
  const { resolvedTheme, setTheme } = useTheme();
  return (
    <Button variant="ghost" size="icon" aria-label="Toggle light and dark theme"
      onClick={() => setTheme(resolvedTheme === "dark" ? "light" : "dark")}>
      <Sun aria-hidden="true" className="hidden dark:block" />
      <Moon aria-hidden="true" className="dark:hidden" />
    </Button>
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
    if (!element || typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver(([entry]) => {
      if (entry.isIntersecting) element.setAttribute("data-motion-started", "");
      element.toggleAttribute("data-in-view", entry.isIntersecting);
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, []);
  return <div ref={ref} className={className} data-motion-scope="">{children}</div>;
}
