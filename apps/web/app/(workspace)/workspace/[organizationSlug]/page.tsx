import type { Metadata } from "next";
import { WorkspaceOverview } from "@/features/overview/workspace-overview";

export const metadata: Metadata = { title: "Overview" };

export default function Page() {
  return <WorkspaceOverview />;
}
