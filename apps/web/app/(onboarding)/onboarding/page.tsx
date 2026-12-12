import type { Metadata } from "next";
import { CreateOrganizationForm } from "@/features/organizations/components/create-organization-form";
import { RequireWorkspaceSignIn } from "@/features/organizations/components/require-workspace-sign-in";

export const metadata: Metadata = { title: "Create your workspace" };

export default function Page() {
  return <RequireWorkspaceSignIn destination="/onboarding"><CreateOrganizationForm /></RequireWorkspaceSignIn>;
}
