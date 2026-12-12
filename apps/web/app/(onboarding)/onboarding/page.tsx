import type { Metadata } from "next";
import { CreateOrganizationForm } from "@/features/organizations/components/create-organization-form";

export const metadata: Metadata = { title: "Create your workspace" };

export default function Page() {
  return <CreateOrganizationForm />;
}
