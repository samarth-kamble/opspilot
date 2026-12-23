import type { ReactNode } from "react";
import { notFound } from "next/navigation";
import { ServiceDetailLayout } from "@/features/monitoring/components/service-detail-layout";
import { isResourceId } from "@/features/organizations/workspace-route";

export default async function Layout({ params, children }: {
  params: Promise<{ serviceId: string }>;
  children: ReactNode;
}) {
  const { serviceId } = await params;
  if (!isResourceId(serviceId)) notFound();
  return <ServiceDetailLayout serviceId={serviceId}>{children}</ServiceDetailLayout>;
}
