"use client";

import type { ReactNode } from "react";
import { SettingsLayout } from "@/components/layouts/settings/settings-layout";
import { accountSettingsLinks } from "@/features/account/routes";
import { workspacePath } from "../../workspace-route";
import { useWorkspace } from "../../workspace-context";
import { managedRoles } from "./permissions";

export function WorkspaceSettingsLayout({ children }: { children: ReactNode }) {
  const organization = useWorkspace();
  const root = `${workspacePath(organization.slug)}/settings`;
  const links = [{ label: "General", href: root }, { label: "Members", href: root + "/members" }];
  if (managedRoles(organization.role).length) links.push({ label: "Invitations", href: root + "/invitations" });
  const personalLinks = accountSettingsLinks.map(({ label, section }) => ({ label, href: root + "/" + section }));
  return (
    <SettingsLayout title="Settings" groups={[
      { label: "Workspace settings", links },
      { label: "Personal settings", links: personalLinks },
    ]}>
      {children}
    </SettingsLayout>
  );
}
