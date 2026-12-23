"use client";

import { useState } from "react";
import { Dialog, DialogTitle } from "@/components/ui/dialog";
import { SettingsDialogContent } from "@/components/layouts/settings/settings-dialog";
import { queryView, useMonitoringScope, useServiceChoices } from "@/features/monitoring/hooks/use-monitoring";
import { IntegrationDetails } from "./integration-details";
import { TokenDisclosure } from "./token-disclosure";
import { useIntegrationActions, useIntegrations } from "./hooks";
import { webhookUrl } from "./api";
import Link from "next/link";
import { SettingsConfirmation } from "@/components/layouts/settings/settings-controls";
import { PagedTable, type TablePage } from "@/components/shared/paged-table";
import { Badge } from "@/components/ui/badge";
import { TableCell } from "@/components/ui/table";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import type { ServiceOptions } from "@/features/monitoring/components/service-select";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import type { Organization } from "@/features/organizations/types/contracts";
import type { Integration } from "./contracts";
import { CreateIntegration } from "./create-integration";

export function IntegrationsList({ state, services, root, role, actions, onPageChange }: {
  state: TablePage<Integration>;
  services?: ServiceOptions;
  root: string;
  role: Organization["role"];
  actions?: Pick<ReturnType<typeof useIntegrationActions>, "issue" | "disable">;
  onPageChange?: (page: number) => void;
}) {
  const canManage = role === "OWNER" || role === "ADMIN";
  const names = new Map(services?.map(({ id, name }) => [id, name]));
  return (
    <section aria-labelledby="integrations-heading" className="min-w-0 space-y-5">
      <header className="flex flex-wrap items-center justify-between gap-4">
        <div className="space-y-1">
          <h2 id="integrations-heading" className="text-lg font-semibold">Alert integrations</h2>
          <p className="text-sm text-muted-foreground">Receive external alerts through service-specific webhooks.</p>
        </div>
        {canManage && <CreateIntegration create={actions && ((values) => actions.issue({ kind: "create", values }))} />}
      </header>
      <PagedTable label="integrations" state={state} onPageChange={onPageChange}
        columns={["Integration", "Service", "Status", "Created", "Token rotated", ...(canManage ? ["Actions"] : [])]}
        empty="No alert integrations configured.">
        {(integration) => <>
          <TableCell className="min-w-40 max-w-72 whitespace-normal">
            <IntegrationDetails item={integration} />
            <div className="mt-1 text-xs text-muted-foreground">Generic webhook</div>
            <code className="mt-1 block text-xs wrap-anywhere select-all">{webhookUrl(integration.id)}</code>
          </TableCell>
          <TableCell>
            <Link className="hover:underline" href={root + "/services/" + integration.serviceId}>
              {names.get(integration.serviceId) ?? <code className="text-xs">{integration.serviceId}</code>}
            </Link>
          </TableCell>
          <TableCell>
            <Badge className={integration.enabled ? "rounded-md bg-success text-success-foreground" : "rounded-md bg-secondary text-secondary-foreground"}>
              {integration.enabled ? "Enabled" : "Disabled"}
            </Badge>
          </TableCell>
          <TableCell><CheckedAt value={integration.createdAt} /></TableCell>
          <TableCell>{integration.rotatedAt ? <CheckedAt value={integration.rotatedAt} /> : "Never"}</TableCell>
          {canManage && <TableCell>{integration.enabled && <div className="flex gap-2">
            <SettingsConfirmation onConfirm={actions && (() => actions.issue({ kind: "rotate", id: integration.id }))}
              action="Rotate token" title={`Rotate the token for ${integration.name}?`}
              description="The previous token becomes invalid immediately. Save the new token and update the sending service." />
            <SettingsConfirmation onConfirm={actions && (() => actions.disable(integration.id))}
              action="Disable" destructive title={`Disable ${integration.name}?`}
              description="New deliveries will stop. Open alerts will be retired administratively without confirming service recovery. Alert history is retained." />
          </div>}</TableCell>}
        </>}
      </PagedTable>
    </section>
  );
}

export function IntegrationsPage() {
  const { scope, enabled } = useMonitoringScope();
  return enabled ? <WorkspaceIntegrations key={scope.auth} /> : null;
}

function WorkspaceIntegrations() {
  const { slug, role } = useWorkspace();
  const [page, setPage] = useState(0);
  const query = useIntegrations(page);
  const choices = useServiceChoices(0, true);
  const actions = useIntegrationActions();
  return <>
    <IntegrationsList root={workspacePath(slug)} role={role} state={queryView(query, "integration list")}
      services={choices.services} onPageChange={setPage} actions={actions} />
    {actions.credential && <Dialog open onOpenChange={(open) => { if (!open) actions.dismiss(); }}>
      <SettingsDialogContent>
        <DialogTitle>One-time credential</DialogTitle>
        <TokenDisclosure token={actions.credential} />
      </SettingsDialogContent>
    </Dialog>}
  </>;
}
