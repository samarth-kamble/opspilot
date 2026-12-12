"use client";

import { useEffect } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { OnboardingPanel } from "@/components/layouts/onboarding-panel";
import { Button } from "@/components/ui/button";
import { useLogout } from "@/features/auth/hooks/use-auth-mutations";
import { useAuthStore } from "@/stores/auth-store";
import { useOrganizations } from "../hooks/use-organizations";

export function WorkspaceHome() {
  const active = useAuthStore((state) => state.organization);
  const query = useOrganizations();
  const organization = query.data?.find((item) => item.id === active?.id && item.role === active.role);
  const router = useRouter();
  const logout = useLogout();

  useEffect(() => {
    if (query.data && !organization) router.replace(query.data.length ? "/organizations" : "/onboarding");
  }, [query.data, organization, router]);

  return (
    <OnboardingPanel className="space-y-5" aria-labelledby="active-workspace">
      <h1 id="active-workspace" className="wrap-anywhere text-3xl font-semibold tracking-tight">
        {organization?.name ?? "Your workspace"}
      </h1>
      {query.isError ? (
        <p role="alert" className="text-sm text-critical">Couldn’t confirm your workspace.</p>
      ) : !organization && (
        <p role="status" className="text-sm text-muted-foreground">Opening your workspace…</p>
      )}
      <div className="flex flex-wrap gap-2 border-t border-border pt-4">
        <Button nativeButton={false} render={<Link href="/organizations" />}>Switch workspace</Button>
        <Button variant="outline" disabled={logout.isPending} onClick={() => logout.mutate()}>Log out</Button>
      </div>
    </OnboardingPanel>
  );
}
