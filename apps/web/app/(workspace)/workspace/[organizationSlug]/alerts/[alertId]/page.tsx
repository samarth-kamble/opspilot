import { notFound } from "next/navigation";
import { AlertDetailPage } from "@/features/alerts/alert-detail";
import { isResourceId } from "@/features/organizations/workspace-route";

export const metadata = { title: "Alert details" };

export default async function Page({ params }: { params: Promise<{ alertId: string }> }) {
  const { alertId } = await params;
  if (!isResourceId(alertId)) notFound();
  return <AlertDetailPage alertId={alertId} />;
}
