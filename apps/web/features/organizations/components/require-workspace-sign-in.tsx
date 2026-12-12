"use client";

import { useEffect, type ReactNode } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { OnboardingPanel } from "@/components/layouts/onboarding-panel";
import { Button } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { useAuthStore } from "@/stores/auth-store";

export function RequireWorkspaceSignIn({ destination, children }: {
  destination: "/onboarding" | "/organizations" | "/workspace";
  children: ReactNode;
}) {
  const status = useAuthStore((state) => state.status);
  const router = useRouter();
  const login = `/login?next=${destination}`;
  useEffect(() => {
    if (status === "anonymous") router.replace(login);
  }, [status, router, login]);

  if (status === "authenticated") return children;
  return (
    <OnboardingPanel className="space-y-4" aria-labelledby="workspace-sign-in">
      <h1 id="workspace-sign-in" className="text-2xl font-semibold tracking-tight">
        {status === "unavailable" ? "Sign in to continue" : "Opening workspaces"}
      </h1>
      {status === "unavailable" ? (
        <Button nativeButton={false} render={<Link href={login} />}>Log in</Button>
      ) : (
        <p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
          <Spinner aria-hidden="true" /> Please wait…
        </p>
      )}
    </OnboardingPanel>
  );
}
