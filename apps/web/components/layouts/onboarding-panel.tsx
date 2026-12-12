import type { ComponentProps } from "react";
import { cn } from "@/lib/utils";

export function OnboardingPanel({ className, ...props }: ComponentProps<"section">) {
  return (
    <section
      className={cn(
        "w-full max-w-lg rounded-xl border border-muted-foreground/35 bg-card p-5 text-card-foreground sm:p-8 md:p-10",
        className,
      )}
      {...props}
    />
  );
}
