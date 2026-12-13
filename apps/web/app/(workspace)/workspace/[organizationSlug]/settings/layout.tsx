import type { ReactNode } from "react";
import { WorkspaceSettingsLayout } from "@/features/organizations/components/settings/workspace-settings-layout";

export default function Layout({ children }: { children: ReactNode }) {
  return <WorkspaceSettingsLayout>{children}</WorkspaceSettingsLayout>;
}
