import Link from "next/link";
import type { ComponentProps } from "react";

import { cn } from "@/lib/utils";
import { OwlMark } from "./owl-mark";

/** Existing OpsPilot owl identity with the requested split wordmark. */
export function Logo({ className, href = "/", onNavigate }: {
  className?: string;
  href?: string;
  onNavigate?: ComponentProps<typeof Link>["onNavigate"];
}) {
  return (
    <Link
      href={href}
      onNavigate={onNavigate}
      aria-label={href === "/" ? "OpsPilot home" : "OpsPilot workspace overview"}
      className={cn("inline-flex w-fit items-center gap-1 text-xl font-semibold tracking-tight text-foreground", className)}
    >
      <span>Ops</span>
      <OwlMark />
      <span>Pilot</span>
    </Link>
  );
}
