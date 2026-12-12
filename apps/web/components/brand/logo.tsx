import Link from "next/link";

import { cn } from "@/lib/utils";
import { OwlMark } from "./owl-mark";

/** Existing OpsPilot owl identity with the requested split wordmark. */
export function Logo({ className }: { className?: string }) {
  return (
    <Link
      href="/"
      aria-label="OpsPilot home"
      className={cn("inline-flex w-fit items-center gap-1 text-xl font-semibold tracking-tight text-foreground", className)}
    >
      <span>Ops</span>
      <OwlMark />
      <span>Pilot</span>
    </Link>
  );
}
