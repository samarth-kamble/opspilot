"use client";

import type { ReactNode } from "react";
import { Building2, Mail, UsersRound, Webhook } from "lucide-react";
import { SettingsLayout, type SettingsLink } from "@/components/layouts/settings/settings-layout";
import { personalSettingsTabs } from "@/features/account/components/personal-settings-tabs";
import { workspacePath } from "../../workspace-route";
import { useWorkspace } from "../../workspace-context";
import { managedRoles } from "./permissions";

export function WorkspaceSettingsLayout({ children }: { children: ReactNode }) {
  const organization = useWorkspace();
  const root = `${workspacePath(organization.slug)}/settings`;
  const links: SettingsLink[] = [
    { label: "General", href: root, icon: Building2 },
    { label: "Members", href: root + "/members", icon: UsersRound },
  ];
  if (managedRoles(organization.role).length) links.push({ label: "Invitations", href: root + "/invitations", icon: Mail });
  links.push({ label: "Integrations", href: root + "/integrations", icon: Webhook });
  const personalLinks = personalSettingsTabs.map(({ label, section, icon }) => ({ label, href: root + "/" + section, icon }));
  return (
    <SettingsLayout title="Settings" groups={[
      { label: "Personal", links: personalLinks },
      { label: "Workspace", links },
    ]}>
      {children}
    </SettingsLayout>
  );
}
