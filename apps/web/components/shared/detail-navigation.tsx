import Link from "next/link";
import { cn } from "@/lib/utils";

export function DetailNavigation({ label, sections, detailsHref, pathname }: {
  label: string;
  sections: readonly { label: string; section: string }[];
  detailsHref: string;
  pathname: string;
}) {
  return (
    <nav aria-label={label} className="flex flex-wrap items-center gap-x-4 gap-y-1">
      {sections.map(({ section, label }) => {
        const href = section ? detailsHref + "/" + section : detailsHref;
        const current = pathname === href;
        return (
          <Link key={section} href={href} aria-current={current ? "page" : undefined}
            className={cn("inline-flex min-h-10 items-center border-b-2 px-1 text-sm font-medium outline-none hover:text-foreground focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-inset",
              current ? "border-primary text-foreground" : "border-transparent text-muted-foreground")}>
            {label}
          </Link>
        );
      })}
    </nav>
  );
}
