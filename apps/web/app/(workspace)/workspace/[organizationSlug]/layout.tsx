import { Suspense, type ReactNode } from "react";
import { cookies } from "next/headers";
import { WorkspaceGate } from "@/features/organizations/components/workspace-gate";

type Props = { children: ReactNode; params: Promise<{ organizationSlug: string }> };

async function WorkspaceRoute({ children, params }: Props) {
  const [{ organizationSlug }, preferences] = await Promise.all([params, cookies()]);
  // SidebarProvider writes this presentation-only preference.
  const defaultOpen = preferences.get("sidebar_state")?.value !== "false";
  return <WorkspaceGate slug={organizationSlug} defaultOpen={defaultOpen}>{children}</WorkspaceGate>;
}

export default function Layout(props: Props) {
  return (
    <Suspense fallback={<p role="status" className="grid min-h-dvh place-items-center text-sm text-muted-foreground">Opening workspace…</p>}>
      <WorkspaceRoute {...props} />
    </Suspense>
  );
}
