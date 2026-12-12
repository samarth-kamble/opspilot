import { cn } from "@/lib/utils";

/** Owl mark from the existing OpsPilot architecture artwork, rendered as a vector. */
export function OwlMark({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 72 76" className={cn("size-6 shrink-0", className)} aria-hidden="true" focusable="false">
      <path
        d="M4 2c1 7 5 10 11 12a35 35 0 0 1 42 0c6-2 10-5 11-12 3 7 2 13-2 18a35 35 0 0 1 6 20c0 20-16 34-36 34S0 60 0 40a35 35 0 0 1 6-20C2 15 1 9 4 2Z"
        className="fill-primary"
      />
      <g className="fill-primary-foreground">
        <circle cx="23" cy="35" r="14" />
        <circle cx="49" cy="35" r="14" />
        <path d="m28 44 8 14 8-14Z" />
      </g>
      <g className="fill-primary">
        <circle cx="24" cy="35" r="7" />
        <circle cx="48" cy="35" r="7" />
      </g>
    </svg>
  );
}
