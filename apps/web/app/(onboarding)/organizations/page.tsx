import type { Metadata } from "next";
import { OrganizationSelection } from "@/features/organizations/components/organization-selection";
import { RequireWorkspaceSignIn } from "@/features/organizations/components/require-workspace-sign-in";

export const metadata: Metadata = { title: "Select a workspace" };

export default function Page() {
  return <RequireWorkspaceSignIn destination="/organizations"><OrganizationSelection /></RequireWorkspaceSignIn>;
}
