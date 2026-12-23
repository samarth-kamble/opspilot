"use client";

import Link from "next/link";
import { ActionContext, useIncidentActions, useIncidents } from "./hooks";
import { useReducer } from "react";
import { PagedTable, type TablePage } from "@/components/shared/paged-table";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NativeSelect, NativeSelectOption } from "@/components/ui/native-select";
import { TableCell } from "@/components/ui/table";
import { severities } from "@/features/alerts/contracts";
import { Severity } from "@/features/alerts/indicators";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import { emptyFilters, filterError, listState, permissions, severity, sources, statuses,
  type Filters, type Incident, type Role } from "./contracts";
import { MetadataDialog } from "./forms";

const selects = [
  ["status", "Status", statuses],
  ["severity", "Severity", Object.fromEntries(severity.options.map(key => [key, severities[key]]))],
  ["source", "Source", sources],
] as const;

export function IncidentList({ state, root, role, filters, change, onPageChange }: {
  state: TablePage<Incident>; root: string; role: Role; filters: Filters;
  change: (change: Partial<Filters>) => void; onPageChange?: (page: number) => void;
}) {
  const filtered = Object.values(filters).some(Boolean);
  const error = filterError(filters);
  return <section className="min-w-0 space-y-6" aria-labelledby="incidents-heading">
    <header className="flex flex-wrap items-center justify-between gap-3">
      <h1 id="incidents-heading" className="text-2xl font-semibold tracking-tight sm:text-3xl">Incidents</h1>
      {permissions(role).write && <MetadataDialog />}
    </header>
    <div role="group" aria-label="Incident filters" className="grid items-end gap-3 sm:grid-cols-2 xl:grid-cols-4">
      <Field>
        <FieldLabel htmlFor="search">Search</FieldLabel>
        <Input id="search" className="h-10" type="search" placeholder="Title or description" maxLength={200}
          value={filters.search} onChange={event => change({ search: event.target.value })} />
      </Field>
      {selects.map(([key, label, options]) => <Field key={key}>
        <FieldLabel htmlFor={key}>{label}</FieldLabel>
        <NativeSelect id={key} className="w-full [&_select]:h-10" value={filters[key]}
          onChange={event => change({ [key]: event.target.value })}>
          <NativeSelectOption value="">All</NativeSelectOption>
          {Object.entries(options).map(([value, text]) => <NativeSelectOption key={value} value={value}>{text}</NativeSelectOption>)}
        </NativeSelect>
      </Field>)}
      <Field>
        <FieldLabel htmlFor="assignedTo">Assigned user ID</FieldLabel>
        <Input id="assignedTo" className="h-10" value={filters.assignedTo} placeholder="All engineers"
          onChange={event => change({ assignedTo: event.target.value })} />
      </Field>
      {(["openedFrom", "openedTo"] as const).map(key => <Field key={key}>
        <FieldLabel htmlFor={key}>{key === "openedFrom" ? "Opened from" : "Opened before"} (UTC)</FieldLabel>
        <Input id={key} type="datetime-local" className="h-10 min-w-0" value={filters[key]}
          onChange={event => change({ [key]: event.target.value })} />
      </Field>)}
      <Button className="h-10" variant="outline" disabled={!filtered} onClick={() => change(emptyFilters)}>Reset filters</Button>
    </div>
    {error && <p role="alert" className="text-sm text-critical">{error}</p>}
    <PagedTable state={state} label="incidents" onPageChange={error ? undefined : onPageChange}
      columns={["Incident", "Severity", "Status", "Source", "Assigned engineer", "Opened", "Actions"]}
      empty={filtered ? "No incidents match these filters." : "No incidents have been opened."}>
      {incident => <>
        <TableCell className="max-w-xs whitespace-normal break-words">
          <Link className="font-medium hover:underline" href={root + "/incidents/" + incident.id}>{incident.title}</Link>
        </TableCell>
        <TableCell><Severity value={incident.severity} /></TableCell>
        <TableCell>{statuses[incident.status]}</TableCell>
        <TableCell>{sources[incident.source]}</TableCell>
        <TableCell>{incident.assignedTo ?? "Unassigned"}</TableCell>
        <TableCell><CheckedAt value={incident.openedAt} /></TableCell>
        <TableCell><Link className="underline underline-offset-4" href={root + "/incidents/" + incident.id + "/timeline"}
          aria-label={"Timeline for " + incident.title}>Timeline</Link></TableCell>
      </>}
    </PagedTable>
  </section>;
}

export function IncidentListPage() {
  const { slug, role } = useWorkspace();
  const [{ filters, page }, dispatch] = useReducer(listState, { filters: emptyFilters, page: 0 });
  const state = useIncidents(filters, page);
  const actions = useIncidentActions();
  return <ActionContext.Provider value={actions}>
    <IncidentList root={workspacePath(slug)} role={role} state={state}
      filters={filters} change={dispatch} onPageChange={dispatch} />
  </ActionContext.Provider>;
}
