"use client";

import Link from "next/link";
import { useRef, useState, type ReactNode } from "react";
import { usePathname, useRouter } from "next/navigation";
import { OnboardingPanel } from "@/components/layouts/onboarding-panel";
import { WorkspaceShell } from "@/components/layouts/workspace/workspace-shell";
import { Button } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { useLogout } from "@/features/auth/hooks/use-auth-mutations";
import { toApiError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import { useActivateOrganization, useOrganizations } from "../hooks/use-organizations";
import { activeWorkspace, isWorkspacePath, workspacePath } from "../workspace-route";
import { WorkspaceContext as ConfirmedWorkspace } from "../workspace-context";
import { OrganizationSwitcher } from "./organization-switcher";
import { RequireWorkspaceSignIn } from "./require-workspace-sign-in";

export function WorkspaceGate({ slug, defaultOpen, children }: {
  slug: string;
  defaultOpen: boolean;
  children: ReactNode;
}) {
  const pathname = usePathname();
  const base = workspacePath(slug);
  const destination = pathname.startsWith(base + "/") ? pathname : base;
  return (
    <RequireWorkspaceSignIn destination={isWorkspacePath(destination) ? destination : "/organizations"} fullPage>
      <WorkspaceContext slug={slug} defaultOpen={defaultOpen}>{children}</WorkspaceContext>
    </RequireWorkspaceSignIn>
  );
}

function WorkspaceContext({ slug, defaultOpen, children }: {
  slug: string;
  defaultOpen: boolean;
  children: ReactNode;
}) {
  const query = useOrganizations();
  const activate = useActivateOrganization();
  const logout = useLogout();
  const active = useAuthStore((state) => state.organization);
  const user = useAuthStore((state) => state.user);
  const router = useRouter();
  const switching = useRef(false);
  const [error, setError] = useState<string | null>(null);

  async function open(id: string) {
    const target = query.data?.find((organization) => organization.id === id);
    if (!target || switching.current) return;
    if (target.slug === slug && active?.id === id && active.role === target.role) return;
    switching.current = true;
    setError(null);
    const userId = user?.id;
    try {
      await activate.mutateAsync(target.id);
      const current = useAuthStore.getState();
      if (current.status === "authenticated" && current.user?.id === userId && current.organization?.id === target.id) {
        router.replace(workspacePath(target.slug));
      }
    } catch (failure) {
      setError(toApiError(failure).message);
    } finally {
      switching.current = false;
    }
  }

  const organizations = query.data;
  const current = organizations && activeWorkspace(organizations, active);
  const target = organizations?.find((organization) => organization.slug === slug);

  if (!query.isError && user && organizations && current?.slug === slug) {
    return (
      <ConfirmedWorkspace.Provider value={current}>
        <WorkspaceShell
          overviewHref={workspacePath(current.slug)}
          defaultOpen={defaultOpen}
          account={user}
          signingOut={logout.isPending}
          onLogout={() => logout.mutate()}
          switcher={<OrganizationSwitcher current={current} organizations={organizations} switching={activate.isPending} onSelect={(id) => void open(id)} />}
        >
          {error && <p role="alert" className="mb-4 text-sm text-critical">{error}</p>}
          {children}
        </WorkspaceShell>
      </ConfirmedWorkspace.Provider>
    );
  }

  return (
    <div className="grid min-h-dvh place-items-center p-4">
      <OnboardingPanel className="space-y-4" aria-labelledby="workspace-status-heading">
        <h1 id="workspace-status-heading" className="wrap-anywhere text-2xl font-semibold tracking-tight">
          {query.isError ? "Couldn’t load the workspace" : !organizations ? "Opening workspace" : target ? target.name : "Workspace unavailable"}
        </h1>
        {query.isError ? (
          <Button disabled={query.isFetching} onClick={() => void query.refetch()}>Try again</Button>
        ) : !organizations ? (
          <p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
            <Spinner aria-hidden="true" /> Please wait…
          </p>
        ) : target && (
          <Button disabled={activate.isPending} onClick={() => void open(target.id)}>
            {activate.isPending ? "Opening workspace…" : "Open workspace"}
          </Button>
        )}
        {error && <p role="alert" className="text-sm text-critical">{error}</p>}
        {(query.isError || organizations) && (
          <Button
            variant="link"
            nativeButton={false}
            render={<Link href={current ? workspacePath(current.slug) : "/organizations"} />}
          >
            {current && current.slug !== slug ? "Go to active workspace" : "View workspaces"}
          </Button>
        )}
      </OnboardingPanel>
    </div>
  );
}
