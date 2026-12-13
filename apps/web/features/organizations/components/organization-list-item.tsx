import { ArrowUpRight } from "lucide-react";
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
    <li className="relative first:[&>button]:rounded-t-xl last:[&>button]:rounded-b-xl">
      <Button
        type="button"
        variant="ghost"
        aria-current={current ? "true" : undefined}
        disabled={!onSelect}
        onClick={() => onSelect?.(organization.id)}
        className={cn(
          "group grid h-auto min-h-18 w-full grid-cols-[minmax(0,1fr)_1.25rem] gap-3 rounded-none px-4 py-3 text-left whitespace-normal focus-visible:-outline-offset-2 sm:grid-cols-[minmax(0,1fr)_7rem_1.25rem] sm:gap-4 sm:px-6",
          current && "before:absolute before:inset-y-3 before:left-0 before:w-0.5 before:rounded-full before:bg-primary",
        )}
      >
        <span className="flex min-w-0 items-center gap-3">
          <Avatar size="lg" aria-hidden="true" className="rounded-lg after:rounded-lg">
            {organization.logo && <AvatarImage className="rounded-lg" src={organization.logo} alt="" referrerPolicy="no-referrer" />}
            <AvatarFallback className={cn("rounded-lg", current && "bg-primary text-primary-foreground")}>
              {Array.from(organization.name)[0]?.toUpperCase()}
            </AvatarFallback>
          </Avatar>
          <span className="min-w-0">
            <span className="block wrap-anywhere font-medium">{organization.name}</span>
            {current && <span className="block text-xs font-normal text-primary">Current workspace</span>}
            <span className="block text-xs font-normal text-muted-surface-foreground sm:hidden">{roleLabels[organization.role]}</span>
          </span>
        </span>
        <span className="hidden text-sm font-normal text-muted-surface-foreground sm:block">{roleLabels[organization.role]}</span>
        {opening
          ? <Spinner aria-hidden="true" className="mx-auto size-4" />
          : <ArrowUpRight aria-hidden="true" className="mx-auto size-4 text-muted-foreground group-hover:text-foreground" />}
      </Button>
    </li>
  );
}
