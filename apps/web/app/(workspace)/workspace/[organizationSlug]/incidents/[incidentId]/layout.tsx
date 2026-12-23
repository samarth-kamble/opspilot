import type { ReactNode } from "react";
import { notFound } from "next/navigation";
import { IncidentLayout } from "@/features/incidents/detail";
import { isResourceId } from "@/features/organizations/workspace-route";

export default async function Layout({ params, children }: {
  params: Promise<{ incidentId: string }>;
  children: ReactNode;
}) {
  const { incidentId } = await params;
  if (!isResourceId(incidentId)) notFound();
  return <IncidentLayout incidentId={incidentId}>{children}</IncidentLayout>;
}
