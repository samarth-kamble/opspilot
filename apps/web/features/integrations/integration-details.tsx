"use client";

import { SettingsList } from "@/components/layouts/settings/settings-controls";
import { SettingsDialogContent, SettingsDialogHeader } from "@/components/layouts/settings/settings-dialog";
import { Button } from "@/components/ui/button";
import { Dialog, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import { queryView } from "@/features/monitoring/hooks/use-monitoring";
import { webhookUrl } from "./api";
import { useIntegration } from "./hooks";
import type { Integration } from "./contracts";

export function IntegrationDetails({ item }: { item: Integration }) {
  return <Dialog>
    <DialogTrigger render={<Button variant="link" className="h-auto max-w-full justify-start p-0 text-left whitespace-normal wrap-anywhere" />}>
      {item.name}
    </DialogTrigger>
    <SettingsDialogContent>
      <SettingsDialogHeader><DialogTitle>Integration details</DialogTitle></SettingsDialogHeader>
      <Metadata id={item.id} />
    </SettingsDialogContent>
  </Dialog>;
}

function Metadata({ id }: { id: string }) {
  const query = useIntegration(id);
  return <SettingsList state={queryView(query, "integration")} label="integration details">
    {(item) => <dl className="grid gap-3 text-sm [&_dt]:text-muted-foreground [&_dd]:wrap-anywhere">
      <div><dt>Name</dt><dd>{item.name}</dd></div>
      <div><dt>Status</dt><dd>{item.enabled ? "Enabled" : "Disabled"}</dd></div>
      <div><dt>Service ID</dt><dd className="font-mono">{item.serviceId}</dd></div>
      <div><dt>Webhook endpoint · POST</dt><dd className="font-mono select-all">{webhookUrl(id)}</dd></div>
      <div><dt>Last updated</dt><dd><CheckedAt value={item.updatedAt} /></dd></div>
    </dl>}
  </SettingsList>;
}
