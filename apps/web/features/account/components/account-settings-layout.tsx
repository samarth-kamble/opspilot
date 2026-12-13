"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useEffect, type ReactNode } from "react";
import { Logo } from "@/components/brand/logo";
import { SettingsLayout } from "@/components/layouts/settings/settings-layout";
import { ColorThemeSwitch } from "@/components/shared/color-theme-switch";
import { Button } from "@/components/ui/button";
import { RequireWorkspaceSignIn } from "@/features/organizations/components/require-workspace-sign-in";
import { Spinner } from "@/components/ui/spinner";
import { useOrganizations } from "@/features/organizations/hooks/use-organizations";
import { activeWorkspace, workspacePath } from "@/features/organizations/workspace-route";
import { useAuthStore } from "@/stores/auth-store";
import { accountSettingsLinks, isAccountSettingsPath, type AccountSettingsPath } from "../routes";

export function AccountSettingsLayout({ children }: { children: ReactNode }) {
  const pathname = usePathname();
  const destination = isAccountSettingsPath(pathname) ? pathname : "/account/profile";
  return (
    <RequireWorkspaceSignIn destination={destination} loadingTitle="Opening account settings" fullPage>
      <AccountSettingsContent path={destination}>{children}</AccountSettingsContent>
    </RequireWorkspaceSignIn>
  );
}

function AccountSettingsContent({ path, children }: { path: AccountSettingsPath; children: ReactNode }) {
  const router = useRouter();
  const active = useAuthStore((state) => state.organization);
  const organizations = useOrganizations();
  const workspace = !organizations.isError && organizations.data && activeWorkspace(organizations.data, active);
  const section = accountSettingsLinks.find(({ href }) => href === path)?.section ?? "account";
  const workspaceDestination = workspace ? `${workspacePath(workspace.slug)}/settings/${section}` : null;

  useEffect(() => {
    if (workspaceDestination) router.replace(workspaceDestination);
  }, [router, workspaceDestination]);

  if (workspaceDestination || (active && organizations.isPending)) {
    return (
      <div role="status" className="grid min-h-dvh place-items-center">
        <Spinner aria-label="Opening settings" />
      </div>
    );
  }

  return (
    <div className="min-h-dvh">
      <header className="border-b border-border">
        <div className="mx-auto flex h-14 max-w-5xl items-center justify-between gap-3 px-4 sm:px-8">
          <Logo />
          <div className="flex items-center gap-1">
            <Button variant="ghost" nativeButton={false} render={<Link href="/organizations" />}>Workspaces</Button>
            <ColorThemeSwitch />
          </div>
        </div>
      </header>
      <main className="mx-auto max-w-5xl px-4 py-8 sm:px-8">
        <SettingsLayout title="Account settings" groups={[{ label: "Personal settings", links: accountSettingsLinks }]}>{children}</SettingsLayout>
      </main>
    </div>
  );
}
