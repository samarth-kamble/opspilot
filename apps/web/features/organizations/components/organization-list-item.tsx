import { ArrowRight } from "lucide-react";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { cn } from "@/lib/utils";

const roleLabels = {
  OWNER: "Owner",
  ADMIN: "Admin",
  ENGINEER: "Engineer",
  VIEWER: "Viewer",
};

export type OrganizationListEntry = {
  id: string;
  name: string;
  slug: string;
  logo?: string | null;
  role: keyof typeof roleLabels;
};

export function OrganizationListItem({
  organization,
  current,
  opening,
  onSelect,
}: {
  organization: OrganizationListEntry;
  current?: boolean;
  opening?: boolean;
  onSelect?: (id: string) => void;
}) {
  return (
    <li className="min-w-0">
      <Button
        type="button"
        variant="ghost"
        aria-current={current ? "true" : undefined}
        disabled={!onSelect}
        onClick={() => onSelect?.(organization.id)}
        className={cn(
          "group grid h-full min-h-40 w-full grid-cols-1 content-between items-stretch gap-4 rounded-xl border border-border bg-card p-4 text-left whitespace-normal text-card-foreground hover:border-primary/50 hover:bg-muted/50 focus-visible:ring-2 focus-visible:ring-ring motion-reduce:transition-none sm:p-5",
          current && "border-primary/45",
        )}
      >
        <span className="flex min-w-0 items-center gap-3">
          <Avatar size="lg" aria-hidden="true" className="size-11 rounded-lg after:rounded-lg">
            {organization.logo && <AvatarImage className="rounded-lg" src={organization.logo} alt="" referrerPolicy="no-referrer" />}
            <AvatarFallback className="rounded-lg bg-primary/10 text-primary">
              {Array.from(organization.name)[0]?.toUpperCase()}
            </AvatarFallback>
          </Avatar>
          <span className="min-w-0">
            <span className="block wrap-anywhere text-base font-semibold">{organization.name}</span>
            <span className="mt-0.5 block wrap-anywhere text-xs font-normal text-muted-foreground">{organization.slug}</span>
          </span>
        </span>
        <span className="flex items-center justify-between gap-3 border-t border-border pt-3">
          <span className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs font-medium text-muted-foreground">
            <span>{roleLabels[organization.role]}</span>
            {current && <span className="text-primary">Current workspace</span>}
          </span>
          <span className="flex min-h-6 shrink-0 items-center gap-2 text-sm text-primary">
            {opening ? <>Opening… <Spinner aria-hidden="true" className="size-4" /></>
              : <>Open <ArrowRight aria-hidden="true" className="size-4 motion-safe:transition-transform motion-safe:group-hover:translate-x-0.5" /></>}
          </span>
        </span>
      </Button>
    </li>
  );
}
