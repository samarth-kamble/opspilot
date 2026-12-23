"use client";

import { useState } from "react";
import Link from "next/link";
import { Webhook } from "lucide-react";
import { PagedTable, type TablePage } from "@/components/shared/paged-table";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NativeSelect, NativeSelectOption } from "@/components/ui/native-select";
import { TableCell } from "@/components/ui/table";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import { ServicePages, ServiceSelect, type ServicePaging, type ServiceOptions } from "@/features/monitoring/components/service-select";
import { monitoringPermissions } from "@/features/monitoring/presentation";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import type { Organization } from "@/features/organizations/types/contracts";
import { conditions, severities, sources, type Alert, type AlertFilters } from "./contracts";
import { AcknowledgeAction, Acknowledgement, Condition, Severity } from "./indicators";

import { queryView, useMonitoringScope, useServiceChoices } from "@/features/monitoring/hooks/use-monitoring";
import { filterError } from "./api";
import { useAcknowledgement, useAlerts, type AcknowledgementControl } from "./hooks";

const initial: AlertFilters = { status: "", severity: "", serviceId: "", source: "", acknowledged: "", from: "", to: "" };
const selects = [
  ["status", "Condition", conditions],
  ["severity", "Severity", severities],
  ["source", "Source", sources],
  ["acknowledged", "Acknowledgement", { true: "Acknowledged", false: "Unacknowledged" }],
] as const;

export function AlertsList({ state, root, role, services, paging, control, filters = initial, onChange, onPageChange }: {
  state: TablePage<Alert>;
  root: string;
  role: Organization["role"];
  services?: ServiceOptions;
  paging?: ServicePaging;
  control?: AcknowledgementControl;
  filters?: AlertFilters;
  onChange: (filters: AlertFilters) => void;
  onPageChange?: (page: number) => void;
}) {
  const writable = monitoringPermissions(role).manage;
  const filtered = Object.values(filters).some(Boolean);
  const invalid = filterError(filters);
  return (
    <section aria-labelledby="alerts-heading" className="min-w-0 space-y-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h1 id="alerts-heading" className="text-2xl font-semibold tracking-tight sm:text-3xl">Alerts</h1>
        <Button variant="outline" className="h-10" nativeButton={false}
          render={<Link href={root + "/settings/integrations"} />}>
          <Webhook aria-hidden="true" /> Integrations
        </Button>
      </header>
      <div role="group" aria-label="Alert filters" className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
        {selects.map(([key, label, options]) => (
          <Field key={key}>
            <FieldLabel htmlFor={key}>{label}</FieldLabel>
            <NativeSelect id={key} name={key} value={filters[key]} className="w-full [&_select]:h-10"
              onChange={(event) => onChange({ ...filters, [key]: event.target.value })}>
              <NativeSelectOption value="">All</NativeSelectOption>
              {Object.entries(options).map(([value, text]) =>
                <NativeSelectOption key={value} value={value}>{text}</NativeSelectOption>)}
            </NativeSelect>
          </Field>
        ))}
        <Field>
          <FieldLabel htmlFor="serviceId">Service</FieldLabel>
          <ServiceSelect id="serviceId" name="serviceId" placeholder="All services" services={services}
            value={filters.serviceId} onChange={(event) => onChange({ ...filters, serviceId: event.target.value })} />
          <ServicePages paging={paging} />
        </Field>
        {(["from", "to"] as const).map((key) => (
          <Field key={key}>
            <FieldLabel htmlFor={key}>{key === "from" ? "First seen from" : "Before"} (UTC)</FieldLabel>
            <Input className="h-10 min-w-0" type="datetime-local" id={key} name={key}
              min="1970-01-01T00:00" max="9999-12-31T23:59" value={filters[key]} aria-invalid={!!invalid}
              aria-describedby={invalid ? "range-error" : undefined}
              onChange={(event) => onChange({ ...filters, [key]: event.target.value })} />
          </Field>
        ))}
        <Button variant="ghost" className="h-10 self-end justify-self-start" disabled={!filtered}
          onClick={() => onChange(initial)}>Clear filters</Button>
        {invalid && <p id="range-error" role="alert" className="col-span-full text-sm text-critical">
          {invalid}
        </p>}
      </div>
      <PagedTable state={state} label="alerts" onPageChange={onPageChange}
        columns={["Alert", "Severity", "Condition", "Acknowledgement", "Source", "First seen", "Last seen",
          ...(writable ? ["Actions"] : [])]}
        empty={filtered ? "No alerts match these filters." : "No alerts have been recorded."}>
        {(alert) => <>
          <TableCell className="min-w-52 max-w-80 whitespace-normal">
            <Link href={root + "/alerts/" + alert.id} className="font-medium wrap-anywhere hover:underline">{alert.title}</Link>
            <div className="mt-1 text-xs wrap-anywhere text-muted-foreground">{alert.serviceName}</div>
          </TableCell>
          <TableCell><Severity value={alert.severity} /></TableCell>
          <TableCell><Condition value={alert.status} /></TableCell>
          <TableCell><Acknowledgement alert={alert} /></TableCell>
          <TableCell>{sources[alert.source]}</TableCell>
          <TableCell className="text-xs tabular-nums"><CheckedAt value={alert.firstSeenAt} /></TableCell>
          <TableCell className="text-xs tabular-nums"><CheckedAt value={alert.lastSeenAt} /></TableCell>
          {writable && <TableCell><AcknowledgeAction control={control} alert={alert} /></TableCell>}
        </>}
      </PagedTable>
    </section>
  );
}

export function AlertsPage() {
  const { scope, enabled } = useMonitoringScope();
  return enabled ? <WorkspaceAlerts key={scope.auth} /> : null;
}

function WorkspaceAlerts() {
  const { slug, role } = useWorkspace();
  const [filters, setFilters] = useState(initial);
  const [page, setPage] = useState(0);
  const [servicePage, setServicePage] = useState(0);
  const choices = useServiceChoices(servicePage, true);
  const query = useAlerts(filters, page);
  const control = useAcknowledgement();

  function change(next: AlertFilters) {
    setPage(0);
    setFilters(next);
  }

  return <AlertsList root={workspacePath(slug)} role={role}
    state={filterError(filters) ? { status: "unavailable" } : queryView(query, "alert list")}
    filters={filters} onChange={change} control={control} onPageChange={setPage}
    services={choices.services} paging={{ ...choices, change: (next) => {
      setServicePage(next);
      change({ ...filters, serviceId: "" });
    } }} />;
}
