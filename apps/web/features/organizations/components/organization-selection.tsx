import Link from "next/link";
import { ArrowRight } from "lucide-react";
import { OnboardingPanel } from "@/components/layouts/onboarding-panel";
import { Button } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { OrganizationListItem, type OrganizationListEntry } from "./organization-list-item";

type ListState =
  | { status: "disconnected" | "loading" | "error" }
  | { status: "ready"; organizations: OrganizationListEntry[] };

export function OrganizationSelection({
  state = { status: "disconnected" },
  onSelect,
}: {
  state?: ListState;
  onSelect?: (id: string) => void;
}) {
  return (
    <OnboardingPanel className="space-y-6" aria-labelledby="select-workspace">
      <h1 id="select-workspace" className="text-3xl leading-tight font-semibold tracking-tight text-balance sm:text-4xl">Select a workspace</h1>
      {state.status === "loading" && (
        <p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
          <Spinner aria-hidden="true" /> Loading workspaces…
        </p>
      )}
      {state.status === "error" && <p role="alert" className="text-sm text-critical">Couldn’t load your workspaces.</p>}
      {state.status === "disconnected" && <p className="text-sm text-muted-foreground">Your workspace list isn’t available yet.</p>}
      {state.status === "ready" && (state.organizations.length ? (
        <ul aria-label="Workspaces" className="divide-y divide-border rounded-xl border border-border">
          {state.organizations.map((organization) => (
            <OrganizationListItem key={organization.id} organization={organization} onSelect={onSelect} />
          ))}
        </ul>
      ) : <p className="text-sm text-muted-foreground">You don’t belong to a workspace yet.</p>)}
      <div className="border-t border-border pt-4">
        <Button nativeButton={false} className="h-10 w-full" render={<Link href="/onboarding" />}>
          Create workspace
          <ArrowRight aria-hidden="true" />
        </Button>
      </div>
    </OnboardingPanel>
  );
}
