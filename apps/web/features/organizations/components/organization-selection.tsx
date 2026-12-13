"use client";

import Link from "next/link";
import { useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { ArrowRight } from "lucide-react";
import { OnboardingPanel } from "@/components/layouts/onboarding-panel";
import { Button } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { toApiError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import { useActivateOrganization, useOrganizations } from "../hooks/use-organizations";
import { workspacePath } from "../workspace-route";
import { OrganizationListItem, type OrganizationListEntry } from "./organization-list-item";

type ListState =
  | { status: "loading" | "error" }
  | { status: "ready"; organizations: OrganizationListEntry[] };

export function OrganizationSelection() {
  const query = useOrganizations();
  const activate = useActivateOrganization();
  const router = useRouter();
  const locked = useRef(false);
  const [failure, setFailure] = useState<string | null>(null);
  const state: ListState = query.isError ? { status: "error" } : query.data
    ? { status: "ready", organizations: query.data } : { status: "loading" };
  async function select(id: string) {
    const target = query.data?.find((organization) => organization.id === id);
    if (locked.current || !target) return;
    locked.current = true;
    setFailure(null);
    try {
      await activate.mutateAsync(id);
      if (useAuthStore.getState().organization?.id === id) router.replace(workspacePath(target.slug));
    } catch (error) {
      setFailure(toApiError(error).message);
    } finally {
      locked.current = false;
    }
  }
  return (
    <OnboardingPanel className="space-y-6" aria-labelledby="select-workspace">
      <h1 id="select-workspace" className="text-3xl leading-tight font-semibold tracking-tight text-balance sm:text-4xl">Select a workspace</h1>
      {state.status === "loading" && (
        <p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
          <Spinner aria-hidden="true" /> Loading workspaces…
        </p>
      )}
      {state.status === "error" && (
        <div className="space-y-2">
          <p role="alert" className="text-sm text-critical">Couldn’t load your workspaces.</p>
          <Button variant="outline" disabled={query.isFetching} onClick={() => void query.refetch()}>Try again</Button>
        </div>
      )}
      {state.status === "ready" && (state.organizations.length ? (
        <ul aria-label="Workspaces" className="divide-y divide-border rounded-xl border border-border">
          {state.organizations.map((organization) => (
            <OrganizationListItem key={organization.id} organization={organization} onSelect={activate.isPending ? undefined : select} />
          ))}
        </ul>
      ) : <p className="text-sm text-muted-foreground">You don’t belong to a workspace yet.</p>)}
      {activate.isPending && <p role="status" className="text-sm text-muted-foreground">Opening workspace…</p>}
      {failure && <p role="alert" className="text-sm text-critical">{failure}</p>}
      <div className="border-t border-border pt-4">
        <Button nativeButton={false} className="h-10 w-full" render={<Link href="/onboarding" />}>
          Create workspace
          <ArrowRight aria-hidden="true" />
        </Button>
      </div>
    </OnboardingPanel>
  );
}
