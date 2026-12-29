"use client";

import { useState } from "react";
import Link from "next/link";
import { CalendarDays, ChevronRight, Webhook } from "lucide-react";
import { SettingsList } from "@/components/layouts/settings/settings-controls";
import { FilterSelect } from "@/components/shared/filter-select";
import { PageControls } from "@/components/shared/page-controls";
import type { TablePage } from "@/components/shared/paged-table";
import { UtcDateTimePicker } from "@/components/shared/utc-date-time-picker";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import {
  ServicePages,
  type ServicePaging,
  type ServiceOptions,
} from "@/features/monitoring/components/service-select";
import { monitoringPermissions } from "@/features/monitoring/presentation";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import type { Organization } from "@/features/organizations/types/contracts";
import {
  conditions,
  severities,
  sources,
  type Alert,
  type AlertFilters,
} from "./contracts";
import {
  AcknowledgeAction,
  Acknowledgement,
  Condition,
  Severity,
} from "./indicators";

import {
  queryView,
  useMonitoringScope,
  useServiceChoices,
} from "@/features/monitoring/hooks/use-monitoring";
import { filterError } from "./api";
import {
  useAcknowledgement,
  useAlerts,
  type AcknowledgementControl,
} from "./hooks";

const initial: AlertFilters = {
  status: "",
  severity: "",
  serviceId: "",
  source: "",
  acknowledged: "",
  from: "",
  to: "",
};
const selects = [
  ["status", "Condition", conditions],
  ["severity", "Severity", severities],
  ["source", "Source", sources],
  [
    "acknowledged",
    "Acknowledgement",
    { true: "Acknowledged", false: "Unacknowledged" },
  ],
] as const;

export function AlertsList({
  state,
  root,
  role,
  services,
  paging,
  control,
  filters = initial,
  onChange,
  onPageChange,
}: {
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
  const columns = writable
    ? "grid-cols-[minmax(0,1.25fr)_4.75rem_6rem_8.5rem_minmax(13.5rem,1.2fr)_minmax(7rem,auto)]"
    : "grid-cols-[minmax(0,1.25fr)_4.75rem_6rem_8.5rem_minmax(13.5rem,1.2fr)]";
  const rowLayout = "@5xl:grid @5xl:items-center @5xl:gap-3 " + columns;
  const dateFiltered = Boolean(filters.from || filters.to);
  return (
    <section
      aria-labelledby="alerts-heading"
      className="@container min-w-0 space-y-5"
    >
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h1
          id="alerts-heading"
          className="text-2xl font-semibold tracking-tight sm:text-3xl"
        >
          Alerts
        </h1>
        <Button
          variant="outline"
          className="h-10"
          nativeButton={false}
          render={<Link href={root + "/settings/integrations"} />}
        >
          <Webhook aria-hidden="true" /> Integrations
        </Button>
      </header>
      <fieldset className="min-w-0 rounded-lg border border-border bg-muted/20">
        <legend className="sr-only">Alert filters</legend>
        <div className="grid gap-3 px-4 pt-3 @xl:grid-cols-2 @5xl:grid-cols-5">
          {selects.map(([key, label, options]) => (
            <Field key={key}>
              <FieldLabel htmlFor={key}>{label}</FieldLabel>
              <FilterSelect
                id={key}
                name={key}
                value={filters[key]}
                options={Object.entries(options).map(([value, text]) => ({
                  value,
                  label: text,
                }))}
                onChange={(next) => onChange({ ...filters, [key]: next })}
              />
            </Field>
          ))}
          <Field>
            <FieldLabel htmlFor="serviceId">Service</FieldLabel>
            <FilterSelect
              id="serviceId"
              name="serviceId"
              value={filters.serviceId}
              disabled={!services?.length}
              allLabel={
                !services
                  ? "Services unavailable"
                  : services.length
                    ? "All services"
                    : "No registered services"
              }
              options={(services ?? []).map(({ id, name }) => ({
                value: id,
                label: name,
              }))}
              onChange={(next) => onChange({ ...filters, serviceId: next })}
            />
            <ServicePages paging={paging} />
          </Field>
        </div>
        <div className="flex flex-wrap items-start justify-between gap-x-4 gap-y-1 px-4 py-2">
          <details className="group min-w-0">
            <summary className="flex min-h-8 w-fit cursor-pointer list-none items-center gap-2 rounded-md text-sm font-medium text-muted-foreground hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring [&::-webkit-details-marker]:hidden">
              <CalendarDays aria-hidden="true" className="size-4" />
              {dateFiltered ? "Date range applied" : "Date range"}
              <ChevronRight
                aria-hidden="true"
                className="size-4 group-open:rotate-90"
              />
            </summary>
            <div className="grid gap-3 pb-2 pt-2 @xl:grid-cols-2">
              {(["from", "to"] as const).map((key) => (
                <Field key={key}>
                  <FieldLabel htmlFor={key}>
                    {key === "from" ? "First seen from" : "Before"} (UTC)
                  </FieldLabel>
                  <UtcDateTimePicker
                    id={key}
                    name={key}
                    value={filters[key]}
                    invalid={!!invalid}
                    describedBy={invalid ? "range-error" : undefined}
                    onChange={(next) =>
                      onChange({ ...filters, [key]: next })
                    }
                  />
                </Field>
              ))}
            </div>
          </details>
          {filtered && (
            <Button
              type="button"
              variant="ghost"
              size="sm"
              onClick={() => onChange(initial)}
            >
              Clear filters
            </Button>
          )}
        </div>
        <div className="px-4 empty:hidden">
          {invalid && (
            <p
              id="range-error"
              role="alert"
              className="pb-3 text-sm text-critical"
            >
              {invalid}
            </p>
          )}
        </div>
      </fieldset>
      <SettingsList
        state={state}
        label="alerts"
        renderState={(content) => (
          <div className="rounded-lg border p-5">{content}</div>
        )}
      >
        {({ items, page, hasNext }) => (
          <>
            {items.length ? (
              <div
                role="table"
                aria-label="Alerts"
                className="overflow-x-auto rounded-lg border bg-card"
              >
                <div role="rowgroup" className="@max-5xl:sr-only">
                  <div
                    role="row"
                    className={`rounded-t-lg border-b bg-muted/50 px-4 py-3 text-xs font-medium text-muted-foreground ${rowLayout}`}
                  >
                    <span role="columnheader">Alert</span>
                    <span role="columnheader">Severity</span>
                    <span role="columnheader">Condition</span>
                    <span role="columnheader">Acknowledgement</span>
                    <span role="columnheader">Activity</span>
                    {writable && (
                      <span role="columnheader" className="text-right">
                        Actions
                      </span>
                    )}
                  </div>
                </div>
                <div role="rowgroup" className="divide-y">
                  {items.map((alert) => (
                    <div
                      key={alert.id}
                      role="row"
                      className={`flex min-w-0 flex-col gap-3 px-4 py-3.5 text-sm hover:bg-muted/25 ${rowLayout}`}
                    >
                      <div role="cell" className="min-w-0 space-y-1">
                        <Link
                          href={root + "/alerts/" + alert.id}
                          className="inline rounded-sm font-semibold wrap-anywhere hover:underline focus-visible:outline-2 focus-visible:outline-ring"
                        >
                          {alert.title}
                        </Link>
                        <div className="text-xs leading-5 wrap-anywhere text-muted-foreground">
                          {alert.serviceName} · {sources[alert.source]}
                        </div>
                      </div>
                      <div role="cell" className="min-w-0">
                        <Severity value={alert.severity} />
                      </div>
                      <div role="cell" className="min-w-0">
                        <Condition value={alert.status} />
                      </div>
                      <div role="cell" className="min-w-0">
                        <Acknowledgement alert={alert} />
                      </div>
                      <div role="cell" className="min-w-0 text-xs tabular-nums">
                        <dl className="space-y-1">
                          <div className="grid grid-cols-[4.5rem_minmax(0,1fr)] gap-1">
                            <dt className="text-muted-foreground">
                              First seen
                            </dt>
                            <dd>
                              <CheckedAt value={alert.firstSeenAt} />
                            </dd>
                          </div>
                          <div className="grid grid-cols-[4.5rem_minmax(0,1fr)] gap-1">
                            <dt className="text-muted-foreground">Last seen</dt>
                            <dd>
                              <CheckedAt value={alert.lastSeenAt} />
                            </dd>
                          </div>
                        </dl>
                      </div>
                      {writable && (
                        <div role="cell" className="@5xl:justify-self-end">
                          {alert.status === "RESOLVED" ? (
                            <span className="inline-flex h-8 items-center gap-1.5 px-2 text-xs font-medium text-muted-foreground">
                              Resolved
                            </span>
                          ) : (
                            <AcknowledgeAction control={control} alert={alert} />
                          )}
                        </div>
                      )}
                    </div>
                  ))}
                </div>
              </div>
            ) : (
              <p className="rounded-lg border p-5 text-sm text-muted-foreground">
                {filtered
                  ? "No alerts match these filters."
                  : "No alerts have been recorded."}
              </p>
            )}
            {(page > 0 || hasNext) && (
              <PageControls
                label="alerts pagination"
                page={page}
                hasNext={hasNext && page < 1000}
                onPageChange={onPageChange}
              />
            )}
          </>
        )}
      </SettingsList>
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

  return (
    <AlertsList
      root={workspacePath(slug)}
      role={role}
      state={
        filterError(filters)
          ? { status: "unavailable" }
          : queryView(query, "alert list")
      }
      filters={filters}
      onChange={change}
      control={control}
      onPageChange={setPage}
      services={choices.services}
      paging={{
        ...choices,
        change: (next) => {
          setServicePage(next);
          change({ ...filters, serviceId: "" });
        },
      }}
    />
  );
}
