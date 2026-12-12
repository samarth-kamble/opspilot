import type { Metadata } from "next";
import { OrganizationSelection } from "@/features/organizations/components/organization-selection";

export const metadata: Metadata = { title: "Select a workspace" };

export default function Page() {
  return <OrganizationSelection />;
}
