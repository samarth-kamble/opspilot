import { ChevronRight } from "lucide-react";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";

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
  onSelect,
}: {
  organization: OrganizationListEntry;
  onSelect?: (id: string) => void;
}) {
  return (
    <li>
      <Button
        type="button"
        variant="ghost"
        disabled={!onSelect}
        onClick={() => onSelect?.(organization.id)}
        className="h-auto w-full justify-start gap-3 whitespace-normal px-2 py-3 text-left"
      >
        <Avatar aria-hidden="true">
          {organization.logo && <AvatarImage src={organization.logo} alt="" referrerPolicy="no-referrer" />}
          <AvatarFallback>{Array.from(organization.name)[0]?.toUpperCase()}</AvatarFallback>
        </Avatar>
        <span className="min-w-0 flex-1">
          <span className="block wrap-anywhere font-medium">{organization.name}</span>
          <span className="block text-xs text-muted-surface-foreground">{roleLabels[organization.role]}</span>
        </span>
        <ChevronRight aria-hidden="true" />
      </Button>
    </li>
  );
}
