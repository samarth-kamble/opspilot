"use client";

import Link from "next/link";
import { useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { Plus } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { toApiError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import { useActivateOrganization, useOrganizations } from "../hooks/use-organizations";
import { activeWorkspace, workspacePath } from "../workspace-route";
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
  const active = useAuthStore((auth) => auth.organization);
  const current = query.data && activeWorkspace(query.data, active);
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
    <section className="mb-auto w-full max-w-3xl space-y-5 pt-2 sm:space-y-6 sm:pt-6" aria-labelledby="select-workspace">
      <div className="flex flex-wrap items-end justify-between gap-4 border-b border-border pb-4">
        <h1 id="select-workspace" className="text-3xl leading-tight font-semibold tracking-tight text-balance sm:text-4xl">Select a workspace</h1>
        <Button nativeButton={false} className="h-10" render={<Link href="/onboarding" />}>
          <Plus aria-hidden="true" />
          Create workspace
        </Button>
      </div>
      <div className="rounded-xl border border-border bg-card text-card-foreground">
        {state.status === "loading" && (
          <p role="status" className="flex items-center gap-2 px-4 py-6 text-sm text-muted-foreground sm:px-6">
            <Spinner aria-hidden="true" /> Loading workspaces…
          </p>
        )}
        {state.status === "error" && (
          <div className="flex flex-wrap items-center justify-between gap-3 px-4 py-6 sm:px-6">
            <p role="alert" className="text-sm text-critical">Couldn’t load your workspaces.</p>
            <Button variant="outline" disabled={query.isFetching} onClick={() => void query.refetch()}>Try again</Button>
          </div>
        )}
        {state.status === "ready" && (state.organizations.length ? (
          <>
            <div aria-hidden="true" className="hidden grid-cols-[minmax(0,1fr)_7rem_1.25rem] gap-4 rounded-t-xl border-b border-border bg-muted/60 px-6 py-2.5 text-xs font-medium text-muted-surface-foreground sm:grid">
              <span>Workspace</span>
              <span>Role</span>
            </div>
            <ul aria-label="Workspaces" aria-busy={activate.isPending} className="divide-y divide-border">
              {state.organizations.map((organization) => (
                <OrganizationListItem
                  key={organization.id}
                  organization={organization}
                  current={organization.id === current?.id}
                  opening={activate.isPending && activate.variables === organization.id}
                  onSelect={activate.isPending ? undefined : select}
                />
              ))}
            </ul>
          </>
        ) : <p className="px-4 py-6 text-sm text-muted-foreground sm:px-6">You don’t belong to a workspace yet.</p>)}
      </div>
      {activate.isPending && <p role="status" className="sr-only">Opening workspace…</p>}
      {failure && (
        <div className="border-l-2 border-critical pl-3">
          <p role="alert" className="text-sm text-critical">{failure}</p>
        </div>
      )}
    </section>
  );
}
