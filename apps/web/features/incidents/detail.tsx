"use client";

import { createContext, useContext, type ReactNode } from "react";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { ArrowRight } from "lucide-react";
import { SettingsList } from "@/components/layouts/settings/settings-controls";
import { DetailNavigation } from "@/components/shared/detail-navigation";
import { ActionContext, useIncidentActions, useIncidentDetail } from "./hooks";
import { Severity } from "@/features/alerts/indicators";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import { useMonitoringScope } from "@/features/monitoring/hooks/use-monitoring";
import { useWorkspaceMembers } from "@/features/organizations/hooks/use-management";
import { useWorkspace } from "@/features/organizations/workspace-context";
import {
  incidentSections,
  workspacePath,
} from "@/features/organizations/workspace-route";
import type { Member } from "@/features/organizations/types/contracts";
import { permissions, sources, type Incident, type Role } from "./contracts";
import { Assignment, Lifecycle, MetadataDialog } from "./forms";
import {
  CopyIdButton,
  IncidentStatusDot,
  LifecycleRail,
  MemberAvatar,
  formatDuration,
  resolveMember,
  shortId,
} from "./indicators";

const IncidentContext = createContext<Incident | null>(null);
export function useIncident() {
  const incident = useContext(IncidentContext);
  if (!incident) throw new Error("Incident context is unavailable.");
  return incident;
}

export function IncidentHeader({
  incident,
  role,
  detailsHref,
  pathname,
}: {
  incident?: Incident;
  role: Role;
  detailsHref: string;
  pathname: string;
}) {
  const duration = incident?.resolvedAt
    ? formatDuration(incident.openedAt, incident.resolvedAt)
    : undefined;
  return (
    <header className="sticky top-0 z-20 space-y-2.5 border-b border-border bg-background pt-2">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div className="min-w-0 space-y-1.5">
          <div className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1.5">
            <h1 className="text-2xl font-semibold tracking-tight wrap-anywhere sm:text-3xl">
              {incident?.title ?? "Incident details"}
            </h1>
            {incident && <Severity value={incident.severity} />}
            {incident && <IncidentStatusDot value={incident.status} />}
          </div>
          {incident && (
            <div className="flex flex-wrap items-center gap-x-2.5 gap-y-1 text-xs text-muted-foreground">
              <CopyIdButton value={incident.id} label="incident ID" />
              <span aria-hidden="true" className="text-border">
                ·
              </span>
              <span>{sources[incident.source]}</span>
              <span aria-hidden="true" className="text-border">
                ·
              </span>
              <span className="tabular-nums">
                Opened <CheckedAt value={incident.openedAt} />
              </span>
              {duration && (
                <>
                  <span aria-hidden="true" className="text-border">
                    ·
                  </span>
                  <span className="tabular-nums">Resolved in {duration}</span>
                </>
              )}
            </div>
          )}
        </div>
        {incident && permissions(role, incident.status).change && (
          <div className="flex shrink-0 flex-wrap gap-2">
            <MetadataDialog incident={incident} />
            <Lifecycle incident={incident} />
          </div>
        )}
      </div>
      <DetailNavigation
        label="Incident sections"
        sections={incidentSections}
        detailsHref={detailsHref}
        pathname={pathname}
      />
    </header>
  );
}

export function IncidentLayout({
  incidentId,
  children,
}: {
  incidentId: string;
  children: ReactNode;
}) {
  const state = useIncidentDetail(incidentId);
  const actions = useIncidentActions();
  const pathname = usePathname();
  const { slug, role, id } = useWorkspace();
  const detailsHref = workspacePath(slug) + "/incidents/" + incidentId;
  const section = incidentSections.find(
    (item) => pathname === detailsHref + "/" + item.section,
  );
  const unavailable = section
    ? section.label + " unavailable."
    : "Incident details are unavailable.";
  const incident =
    state.status === "ready" &&
    state.data.organizationId === id &&
    state.data.id.toLowerCase() === incidentId.toLowerCase()
      ? state.data
      : undefined;
  return (
    <ActionContext.Provider key={incidentId} value={actions}>
      <div className="min-w-0 space-y-6">
        <IncidentHeader {...{ incident, role, detailsHref, pathname }} />
        {incident ? (
          <IncidentContext.Provider value={incident}>
            {children}
          </IncidentContext.Provider>
        ) : state.status === "loading" || state.status === "error" ? (
          <SettingsList state={state} label="incident">
            {() => null}
          </SettingsList>
        ) : (
          <p className="text-sm text-muted-foreground">{unavailable}</p>
        )}
      </div>
    </ActionContext.Provider>
  );
}

const alertDescriptionPattern =
  /^Alert ([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}) opened at ([0-9T:.+-]+Z) via ([A-Z0-9_]+)$/i;

const alertSourceLabels: Record<string, string> = {
  HEALTH_CHECK: "Health check",
  WEBHOOK: "Webhook",
  MANUAL: "Manual",
  API: "API",
};

function formatAlertSource(source: string) {
  const key = source.toUpperCase();
  return (
    alertSourceLabels[key] ??
    key
      .toLowerCase()
      .split("_")
      .map((part) => (part ? part[0].toUpperCase() + part.slice(1) : ""))
      .join(" ")
  );
}

function FormattedDescription({ text, root }: { text: string; root?: string }) {
  const match = alertDescriptionPattern.exec(text.trim());
  if (!match) {
    return (
      <p className="max-w-[68ch] text-sm leading-6 whitespace-pre-wrap break-words text-foreground">
        {text}
      </p>
    );
  }
  const [, alertId, openedAt, source] = match;
  const normalizedId = alertId.toLowerCase();
  const validDate = Number.isFinite(new Date(openedAt).getTime());

  return (
    <p className="max-w-[68ch] text-sm leading-6 text-foreground">
      Alert{" "}
      {root ? (
        <Link
          href={`${root}/alerts/${normalizedId}`}
          title={`Open alert ${normalizedId}`}
          className="font-mono text-xs text-foreground underline decoration-border underline-offset-4 transition-colors hover:decoration-foreground focus-visible:outline-2 focus-visible:outline-ring"
        >
          {shortId(normalizedId)}
        </Link>
      ) : (
        <span className="font-mono text-xs" title={normalizedId}>
          {shortId(normalizedId)}
        </span>
      )}{" "}
      opened at{" "}
      <span className="tabular-nums">
        {validDate ? <CheckedAt value={openedAt} /> : openedAt}
      </span>{" "}
      via {formatAlertSource(source)}.
    </p>
  );
}

export function IncidentOverview({
  incident,
  role,
  members,
  root,
}: {
  incident: Incident;
  role: Role;
  members?: readonly Member[];
  root?: string;
}) {
  const assignee = resolveMember(members, incident.assignedTo);
  const canChange = permissions(role, incident.status).change;
  const duration = incident.resolvedAt
    ? formatDuration(incident.openedAt, incident.resolvedAt)
    : undefined;
  const detailsHref = root ? `${root}/incidents/${incident.id}` : undefined;
  const timestamps: [string, string][] = (
    [
      ["Opened", incident.openedAt],
      ["Investigating", incident.investigatingAt],
      ["Mitigated", incident.mitigatedAt],
      ["Resolved", incident.resolvedAt],
      ["Updated", incident.updatedAt],
    ] satisfies [string, string | null][]
  ).filter((entry): entry is [string, string] => !!entry[1]);

  return (
    <div className="grid min-w-0 items-start gap-8 xl:grid-cols-[minmax(0,1fr)_18rem]">
      <div className="min-w-0 space-y-6">
        <LifecycleRail incident={incident} />

        <section aria-labelledby="incident-description-heading" className="space-y-2.5 border-b border-border pb-6">
          <h2
            id="incident-description-heading"
            className="text-xs font-medium text-muted-foreground"
          >
            Description
          </h2>
          {incident.description ? (
            <FormattedDescription text={incident.description} root={root} />
          ) : (
            <p className="text-sm text-muted-foreground">
              No description provided.
            </p>
          )}
        </section>

        {incident.resolutionSummary && (
          <section
            aria-labelledby="incident-resolution-heading"
            className="space-y-2.5"
          >
            <h2
              id="incident-resolution-heading"
              className="text-xs font-medium text-muted-foreground"
            >
              Resolution summary
            </h2>
            <div className="max-w-[68ch] rounded-lg border border-border bg-card px-4 py-3.5">
              <p className="text-sm leading-6 whitespace-pre-wrap break-words text-foreground">
                {incident.resolutionSummary}
              </p>
            </div>
          </section>
        )}

        {incident.rootCause && (
          <section
            aria-labelledby="incident-root-cause-heading"
            className="space-y-2.5 border-t border-border pt-6"
          >
            <h2
              id="incident-root-cause-heading"
              className="text-xs font-medium text-muted-foreground"
            >
              Root cause
            </h2>
            <p className="max-w-[68ch] text-sm leading-6 whitespace-pre-wrap break-words text-foreground">
              {incident.rootCause}
            </p>
          </section>
        )}
      </div>

      <aside
        aria-label="Incident details"
        className="min-w-0 space-y-5 border-t border-border pt-6 xl:sticky xl:top-32 xl:border-t-0 xl:border-l xl:pt-0 xl:pl-6"
      >
        <h2 className="text-sm font-medium text-foreground">Details</h2>

        <dl className="space-y-3 text-xs">
          <div className="flex items-center justify-between gap-3">
            <dt className="text-muted-foreground">Assignee</dt>
            <dd className="min-w-0 text-right">
              {assignee ? (
                <span className="inline-flex max-w-full items-center gap-1.5 text-foreground">
                  <MemberAvatar name={assignee.name} />
                  <span className="truncate">{assignee.name}</span>
                </span>
              ) : incident.assignedTo ? (
                <span className="inline-flex items-center gap-1 font-mono text-foreground">
                  <span>{shortId(incident.assignedTo)}</span>
                  <CopyIdButton
                    value={incident.assignedTo}
                    label="assignee ID"
                    compact
                  />
                </span>
              ) : (
                <span className="text-muted-foreground">Unassigned</span>
              )}
            </dd>
          </div>
          <div className="flex items-center justify-between gap-3">
            <dt className="text-muted-foreground">Source</dt>
            <dd className="text-foreground">{sources[incident.source]}</dd>
          </div>
          {duration && (
            <div className="flex items-center justify-between gap-3">
              <dt className="text-muted-foreground">Duration</dt>
              <dd className="font-mono text-foreground tabular-nums">
                {duration}
              </dd>
            </div>
          )}
        </dl>

        {canChange && (
          <div className="flex flex-wrap gap-2">
            <Assignment incident={incident} />
          </div>
        )}

        <dl className="space-y-2.5 border-t border-border pt-4 text-xs">
          {timestamps.map(([label, value]) => (
            <div
              key={label}
              className="flex flex-wrap items-center justify-between gap-2"
            >
              <dt className="text-muted-foreground">{label}</dt>
              <dd className="text-foreground tabular-nums">
                <CheckedAt value={value} />
              </dd>
            </div>
          ))}
        </dl>

        {detailsHref && (
          <nav
            aria-label="Related incident views"
            className="flex flex-col gap-1.5 border-t border-border pt-4 text-xs"
          >
            <Link
              href={`${detailsHref}/timeline`}
              className="inline-flex items-center justify-between rounded-sm py-1 text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring"
            >
              <span>View timeline</span>
              <ArrowRight aria-hidden="true" className="size-3.5" />
            </Link>
            <Link
              href={`${detailsHref}/alerts`}
              className="inline-flex items-center justify-between rounded-sm py-1 text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring"
            >
              <span>Associated alerts</span>
              <ArrowRight aria-hidden="true" className="size-3.5" />
            </Link>
          </nav>
        )}
      </aside>
    </div>
  );
}

export function Overview() {
  const incident = useIncident();
  const { slug, role } = useWorkspace();
  const { enabled } = useMonitoringScope();
  const membersQuery = useWorkspaceMembers(enabled);
  return (
    <IncidentOverview
      incident={incident}
      role={role}
      members={membersQuery.data}
      root={workspacePath(slug)}
    />
  );
}
