import type { Metadata } from "next";
import { RequireWorkspaceSignIn } from "@/features/organizations/components/require-workspace-sign-in";
import { WorkspaceHome } from "@/features/organizations/components/workspace-home";

export const metadata: Metadata = { title: "Workspace" };

export default function Page() {
  return <RequireWorkspaceSignIn destination="/workspace"><WorkspaceHome /></RequireWorkspaceSignIn>;
}
