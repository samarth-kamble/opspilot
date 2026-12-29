"use client";

import Link from "next/link";
import { useReducer } from "react";
import { ArrowRight, Search } from "lucide-react";
import { ActionContext, useIncidentActions, useIncidents } from "./hooks";
import { FilterSelect } from "@/components/shared/filter-select";
import { PagedTable, type TablePage } from "@/components/shared/paged-table";
import { UtcDateTimePicker } from "@/components/shared/utc-date-time-picker";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { TableCell } from "@/components/ui/table";
import { severities } from "@/features/alerts/contracts";
import { Severity } from "@/features/alerts/indicators";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import { useMonitoringScope } from "@/features/monitoring/hooks/use-monitoring";
import { useWorkspaceMembers } from "@/features/organizations/hooks/use-management";
import type { Member } from "@/features/organizations/types/contracts";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import {
  emptyFilters, filterError, listState, permissions, severity, sources, statuses,
  type Filters, type Incident, type Role,
} from "./contracts";
import { MetadataDialog } from "./forms";
import {
  IncidentStatusDot, MemberAvatar, formatDuration, resolveMember, shortId,
} from "./indicators";

const selects = [
  ["status", "Status", statuses],
  ["severity", "Severity", Object.fromEntries(severity.options.map(key => [key, severities[key]]))],
  ["source", "Source", sources],
] as const;

export function IncidentList({ state, root, role, filters, members, change, onPageChange }: {
  state: TablePage<Incident>;
  root: string;
  role: Role;
  filters: Filters;
  members?: readonly Member[];
  change: (change: Partial<Filters>) => void;
  onPageChange?: (page: number) => void;
}) {
  const filtered = Object.values(filters).some(Boolean);
  const error = filterError(filters);
  const count = state.status === "ready" ? state.data.items.length : undefined;

  return (
    <section className="min-w-0 space-y-6" aria-labelledby="incidents-heading">
      <header className="flex flex-wrap items-center justify-between gap-4 border-b border-border pb-5">
        <div className="flex flex-wrap items-baseline gap-3">
          <h1 id="incidents-heading" className="text-2xl font-semibold tracking-tight sm:text-3xl">Incidents</h1>
          {count !== undefined && count > 0 && (
            <span className="text-sm text-muted-foreground tabular-nums">
              {count} {count === 1 ? "incident" : "incidents"}
            </span>
          )}
        </div>
        {permissions(role).write && <MetadataDialog />}
      </header>

      <div role="group" aria-label="Incident filters" className="grid items-end gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <Field>
          <FieldLabel htmlFor="search" className="text-xs text-muted-foreground">Search</FieldLabel>
          <div className="relative">
            <Search aria-hidden="true" className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground" />
            <Input
              id="search"
              className="h-9 pl-9 text-sm"
              type="search"
              placeholder="Title or description"
              maxLength={200}
              value={filters.search}
              onChange={event => change({ search: event.target.value })}
            />
          </div>
        </Field>
        {selects.map(([key, label, options]) => (
          <Field key={key}>
            <FieldLabel htmlFor={key} className="text-xs text-muted-foreground">{label}</FieldLabel>
            <FilterSelect
              id={key}
              value={filters[key]}
              options={Object.entries(options).map(([value, text]) => ({
                value,
                label: text,
              }))}
              onChange={next => change({ [key]: next })}
            />
          </Field>
        ))}
        <Field>
          <FieldLabel htmlFor="assignedTo" className="text-xs text-muted-foreground">Assigned user ID</FieldLabel>
          <Input
            id="assignedTo"
            className="h-9 text-sm"
            value={filters.assignedTo}
            placeholder="All engineers"
            onChange={event => change({ assignedTo: event.target.value })}
          />
        </Field>
        {(["openedFrom", "openedTo"] as const).map(key => (
          <Field key={key}>
            <FieldLabel htmlFor={key} className="text-xs text-muted-foreground">
              {key === "openedFrom" ? "Opened from" : "Opened before"} (UTC)
            </FieldLabel>
            <UtcDateTimePicker
              id={key}
              value={filters[key]}
              invalid={!!error && error.toLowerCase().includes("utc")}
              onChange={next => change({ [key]: next })}
            />
          </Field>
        ))}
        <Button
          type="button"
          className="h-9"
          variant="outline"
          disabled={!filtered}
          onClick={() => change(emptyFilters)}
        >
          Reset filters
        </Button>
      </div>

      {error && <p role="alert" className="text-sm text-critical">{error}</p>}

      <PagedTable
        state={state}
        label="incidents"
        onPageChange={error ? undefined : onPageChange}
        columns={["Incident", "Severity", "Status", "Source", "Assigned engineer", "Opened", "Actions"]}
        empty={filtered ? "No incidents match these filters." : "No incidents have been opened."}
      >
        {incident => {
          const assignee = resolveMember(members, incident.assignedTo);
          const duration = incident.resolvedAt ? formatDuration(incident.openedAt, incident.resolvedAt) : undefined;
          const href = root + "/incidents/" + incident.id;
          return (
            <>
              <TableCell className="max-w-xs whitespace-normal break-words">
                <div className="min-w-0 space-y-0.5">
                  <Link
                    className="block rounded-sm font-medium text-foreground underline-offset-4 hover:underline focus-visible:outline-2 focus-visible:outline-ring"
                    href={href}
                  >
                    {incident.title}
                  </Link>
                  <span className="block font-mono text-xs text-muted-foreground" title={incident.id}>
                    {shortId(incident.id)}
                  </span>
                </div>
              </TableCell>
              <TableCell><Severity value={incident.severity} /></TableCell>
              <TableCell><IncidentStatusDot value={incident.status} className="text-xs" /></TableCell>
              <TableCell className="text-xs text-muted-foreground">{sources[incident.source]}</TableCell>
              <TableCell className="text-xs">
                {assignee ? (
                  <span className="inline-flex items-center gap-1.5 text-foreground">
                    <MemberAvatar name={assignee.name} />
                    <span>{assignee.name}</span>
                  </span>
                ) : incident.assignedTo ? (
                  <span className="font-mono text-muted-foreground" title={incident.assignedTo}>
                    {shortId(incident.assignedTo)}
                  </span>
                ) : (
                  <span className="text-muted-foreground">Unassigned</span>
                )}
              </TableCell>
              <TableCell className="text-xs tabular-nums">
                <div className="space-y-0.5">
                  <span className="block text-foreground"><CheckedAt value={incident.openedAt} /></span>
                  {duration && (
                    <span className="block text-muted-foreground">Resolved in {duration}</span>
                  )}
                </div>
              </TableCell>
              <TableCell>
                <Link
                  className="inline-flex items-center gap-1 rounded-sm text-xs font-medium text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring"
                  href={href + "/timeline"}
                  aria-label={"Timeline for " + incident.title}
                >
                  <span>Timeline</span>
                  <ArrowRight aria-hidden="true" className="size-3.5" />
                </Link>
              </TableCell>
            </>
          );
        }}
      </PagedTable>
    </section>
  );
}

export function IncidentListPage() {
  const { slug, role } = useWorkspace();
  const [{ filters, page }, dispatch] = useReducer(listState, { filters: emptyFilters, page: 0 });
  const state = useIncidents(filters, page);
  const { enabled } = useMonitoringScope();
  const membersQuery = useWorkspaceMembers(enabled);
  const actions = useIncidentActions();
  return (
    <ActionContext.Provider value={actions}>
      <IncidentList
        root={workspacePath(slug)}
        role={role}
        state={state}
        filters={filters}
        members={membersQuery.data}
        change={dispatch}
        onPageChange={dispatch}
      />
    </ActionContext.Provider>
  );
}
