"use client";

import Link from "next/link";
import { useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { Building2, Plus } from "lucide-react";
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
    <section className="mb-auto w-full space-y-6 sm:space-y-8" aria-labelledby="select-workspace">
      <header className="border-b border-border pb-5 sm:pb-6">
        <h1 id="select-workspace" className="text-3xl leading-tight font-semibold tracking-tight text-balance sm:text-4xl">Select a workspace</h1>
      </header>
      <div className="grid items-start gap-6 lg:grid-cols-[minmax(0,1fr)_minmax(15rem,26%)] xl:gap-8">
        <div className="min-w-0 space-y-4">
          {failure && <p role="alert" className="rounded-md border border-critical/30 bg-critical/5 px-4 py-3 text-sm text-critical">{failure}</p>}
          {state.status === "loading" && (
            <p role="status" className="flex items-center gap-2 rounded-xl border border-border bg-card px-4 py-6 text-sm text-muted-foreground sm:px-6">
              <Spinner aria-hidden="true" /> Loading workspaces…
            </p>
          )}
          {state.status === "error" && (
            <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border bg-card px-4 py-6 sm:px-6">
              <p role="alert" className="text-sm text-critical">Couldn’t load your workspaces.</p>
              <Button variant="outline" disabled={query.isFetching} onClick={() => void query.refetch()}>Try again</Button>
            </div>
          )}
          {state.status === "ready" && (state.organizations.length ? (
              <ul aria-label="Workspaces" aria-busy={activate.isPending} className="grid grid-cols-[repeat(auto-fit,minmax(min(100%,20rem),1fr))] gap-4">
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
          ) : <p className="rounded-xl border border-dashed border-border px-4 py-8 text-sm text-muted-foreground sm:px-6">You don’t belong to a workspace yet.</p>)}
        </div>
        <aside aria-label="Workspace creation" className="space-y-4 rounded-xl border border-border bg-muted/50 p-5 sm:p-6">
          <span className="flex size-10 items-center justify-center rounded-lg border border-primary/20 bg-primary/10 text-primary">
            <Building2 className="size-5" aria-hidden="true" />
          </span>
          <Button nativeButton={false} className="h-10 w-full justify-start px-3" render={<Link href="/onboarding" />}>
            <Plus aria-hidden="true" />
            Create workspace
          </Button>
        </aside>
      </div>
      {activate.isPending && <p role="status" className="sr-only">Opening workspace…</p>}
    </section>
  );
}
