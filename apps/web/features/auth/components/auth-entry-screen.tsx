"use client";

import { useEffect } from "react";
import { useRouter } from "next/navigation";
import { useAuthStore } from "@/stores/auth-store";
import { afterSignIn } from "@/lib/auth/navigation";
import { useOrganizations } from "@/features/organizations/hooks/use-organizations";
import { activeWorkspace, workspacePath } from "@/features/organizations/workspace-route";
import { Button } from "@/components/ui/button";
import { useLogout } from "../hooks/use-auth-mutations";
import { AuthMessage } from "./auth-message";
import { AuthScreen } from "./auth-screen";
import { AuthLink } from "./auth-navigation";
import { SocialButtons } from "./social-buttons";
import { CredentialForm } from "./credential-form";

export function AuthEntryScreen({ kind }: { kind: "login" | "register" }) {
  const status = useAuthStore((state) => state.status);
  const user = useAuthStore((state) => state.user);
  const active = useAuthStore((state) => state.organization);
  const router = useRouter();
  const organizations = useOrganizations();
  const logout = useLogout();
  const { error: logoutError, reset: resetLogout } = logout;
  useEffect(() => {
    if (status === "authenticated" && logoutError) resetLogout();
  }, [status, logoutError, resetLogout]);
  useEffect(() => {
    if (status !== "authenticated") return;
    const next = afterSignIn();
    if (next !== "/login") {
      router.replace(next);
    } else if (organizations.data) {
      const current = activeWorkspace(organizations.data, active);
      router.replace(current ? workspacePath(current.slug) : organizations.data.length ? "/organizations" : "/onboarding");
    }
  }, [status, active, organizations.data, router]);
  if (status === "authenticated" && user)
    return (
      <AuthScreen title="You’re signed in" icon="success">
        <p className="text-center text-sm text-muted-foreground">
          {user.email}
        </p>
        {organizations.isError ? (
          <>
            <AuthMessage error>Couldn’t load your workspaces.</AuthMessage>
            <Button type="button" className="w-full" onClick={() => void organizations.refetch()}>Try again</Button>
          </>
        ) : (
          <p role="status" className="text-center text-sm text-muted-foreground">Opening workspaces…</p>
        )}
        <Button
          type="button"
          variant="outline"
          className="h-11 w-full"
          disabled={logout.isPending}
          onClick={() => logout.mutate()}
        >
          {logout.isPending ? "Signing out…" : "Log out"}
        </Button>
      </AuthScreen>
    );
  return (
    <AuthScreen
      title={
        kind === "login" ? "Log in to OpsPilot" : "Create your OpsPilot account"
      }
      footer={
        kind === "login" ? (
          <>
            New to OpsPilot?{" "}
            <AuthLink
              href="/register"
              className="font-medium text-primary underline-offset-4 hover:underline"
            >
              Create an account
            </AuthLink>
          </>
        ) : (
          <>
            Already have an account?{" "}
            <AuthLink
              href="/login"
              className="font-medium text-primary underline-offset-4 hover:underline"
            >
              Log in
            </AuthLink>
          </>
        )
      }
    >
      <SocialButtons />
      {logoutError && <AuthMessage error>{logoutError.message}</AuthMessage>}
      <CredentialForm kind={kind} />
    </AuthScreen>
  );
}
