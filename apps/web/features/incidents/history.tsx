"use client";

import { useMemo, useState, type ReactNode } from "react";
import Link from "next/link";
import {
  Activity,
  AlertTriangle,
  ArrowRight,
  ArrowRightLeft,
  ArrowUpDown,
  Bell,
  Check,
  ChevronRight,
  MessageSquare,
  UserRound,
} from "lucide-react";
import { useTimeline, useAssociations } from "./hooks";
import { SettingsList } from "@/components/layouts/settings/settings-controls";
import { PageControls } from "@/components/shared/page-controls";
import { PagedTable, type TablePage } from "@/components/shared/paged-table";
import { Button } from "@/components/ui/button";
import { TableCell } from "@/components/ui/table";
import { CheckedAt } from "@/features/monitoring/components/health-status";
import { useMonitoringScope } from "@/features/monitoring/hooks/use-monitoring";
import { useWorkspaceMembers } from "@/features/organizations/hooks/use-management";
import type { Member } from "@/features/organizations/types/contracts";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import { cn } from "@/lib/utils";
import {
  events,
  permissions,
  statuses,
  type AlertReference,
  type Incident,
  type Role,
  type Status,
  type TimelineEvent,
} from "./contracts";
import { useIncident } from "./detail";
import { AssociateAlert, InvestigationNote } from "./forms";
import {
  CopyIdButton,
  LifecycleRail,
  MemberAvatar,
  resolveMember,
  shortId,
} from "./indicators";

type HistoryProps<T> = {
  role: Role;
  status: Status;
  id?: string;
  state: TablePage<T>;
  onPageChange?: (page: number) => void;
  incident?: Incident;
  members?: readonly Member[];
  root?: string;
};

type TimelineFilter = "ALL" | "NOTES" | "STATUS" | "ALERTS";

const eventIcons: Record<TimelineEvent["eventType"], typeof Activity> = {
  INCIDENT_CREATED: Activity,
  INCIDENT_UPDATED: Activity,
  STATUS_CHANGED: ArrowRightLeft,
  SEVERITY_CHANGED: AlertTriangle,
  ASSIGNED: UserRound,
  UNASSIGNED: UserRound,
  ALERT_LINKED: Bell,
  ALERT_RESOLUTION_RECORDED: Bell,
  NOTE_ADDED: MessageSquare,
  INCIDENT_RESOLVED: Check,
};

const eventFilterGroup: Record<
  TimelineEvent["eventType"],
  Exclude<TimelineFilter, "ALL"> | "OTHER"
> = {
  INCIDENT_CREATED: "STATUS",
  INCIDENT_UPDATED: "OTHER",
  STATUS_CHANGED: "STATUS",
  SEVERITY_CHANGED: "STATUS",
  ASSIGNED: "OTHER",
  UNASSIGNED: "OTHER",
  ALERT_LINKED: "ALERTS",
  ALERT_RESOLUTION_RECORDED: "ALERTS",
  NOTE_ADDED: "NOTES",
  INCIDENT_RESOLVED: "STATUS",
};

const statusChangePattern =
  /^Status changed from (OPEN|INVESTIGATING|MITIGATED|RESOLVED) to (OPEN|INVESTIGATING|MITIGATED|RESOLVED)$/;
const uuidPattern =
  /([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/gi;

function extractFirstUuid(text: string) {
  uuidPattern.lastIndex = 0;
  return uuidPattern.exec(text)?.[1]?.toLowerCase();
}

function renderMessageWithAlertLinks(
  message: string,
  root?: string,
): ReactNode {
  const parts: ReactNode[] = [];
  let lastIndex = 0;
  uuidPattern.lastIndex = 0;
  let match: RegExpExecArray | null;
  while ((match = uuidPattern.exec(message)) !== null) {
    if (match.index > lastIndex) parts.push(message.slice(lastIndex, match.index));
    const uuid = match[1].toLowerCase();
    parts.push(
      root ? (
        <Link
          key={`${uuid}-${match.index}`}
          href={`${root}/alerts/${uuid}`}
          className="font-mono text-xs text-foreground underline decoration-border underline-offset-4 transition-colors hover:decoration-foreground focus-visible:outline-2 focus-visible:outline-ring"
          title={`Open alert ${uuid}`}
        >
          {shortId(uuid)}
        </Link>
      ) : (
        <span
          key={`${uuid}-${match.index}`}
          className="font-mono text-xs text-foreground"
        >
          {match[1]}
        </span>
      ),
    );
    lastIndex = match.index + match[0].length;
  }
  if (lastIndex < message.length) parts.push(message.slice(lastIndex));
  return parts.length ? parts : message;
}

function TimelineMessage({
  event,
  root,
}: {
  event: TimelineEvent;
  root?: string;
}) {
  const statusMatch =
    event.eventType === "STATUS_CHANGED" ||
    event.eventType === "INCIDENT_RESOLVED"
      ? statusChangePattern.exec(event.message.trim())
      : null;
  if (statusMatch) {
    const from = statusMatch[1] as Status;
    const to = statusMatch[2] as Status;
    return (
      <span className="inline-flex flex-wrap items-center gap-1.5 text-sm text-muted-foreground">
        <span>moved this from</span>
        <span className="font-medium text-foreground">{statuses[from]}</span>
        <ArrowRight
          aria-hidden="true"
          className="size-3.5 text-muted-foreground"
        />
        <span className="font-medium text-foreground">{statuses[to]}</span>
      </span>
    );
  }
  if (event.eventType === "ALERT_RESOLUTION_RECORDED") {
    const alertId = extractFirstUuid(event.message);
    return (
      <div className="space-y-1">
        <p className="text-sm leading-6 wrap-anywhere whitespace-pre-wrap text-muted-foreground">
          {event.message}
        </p>
        {alertId && root && (
          <Link
            href={`${root}/alerts/${alertId}`}
            className="inline-block font-mono text-xs text-muted-foreground underline decoration-border underline-offset-4 hover:text-foreground hover:decoration-foreground focus-visible:outline-2 focus-visible:outline-ring"
          >
            View alert {shortId(alertId)}
          </Link>
        )}
      </div>
    );
  }
  if (
    event.eventType === "INCIDENT_CREATED" ||
    event.eventType === "ALERT_LINKED"
  ) {
    return (
      <p className="text-sm leading-6 wrap-anywhere whitespace-pre-wrap text-muted-foreground">
        {renderMessageWithAlertLinks(event.message, root)}
      </p>
    );
  }
  return (
    <p className="text-sm leading-6 wrap-anywhere whitespace-pre-wrap text-muted-foreground">
      {event.message}
    </p>
  );
}

function ActorLabel({
  event,
  members,
}: {
  event: TimelineEvent;
  members?: readonly Member[];
}) {
  if (event.actorType === "SYSTEM") {
    return <span className="font-medium text-foreground">System</span>;
  }
  const member = resolveMember(members, event.actorId);
  if (member) {
    return (
      <span className="inline-flex items-center gap-1.5">
        <MemberAvatar name={member.name} />
        <span className="font-medium text-foreground">{member.name}</span>
      </span>
    );
  }
  return (
    <span className="inline-flex items-center gap-1 text-muted-foreground">
      <span>
        User
        {event.actorId && (
          <>
            {" "}
            ·{" "}
            <span
              className="font-mono text-xs break-all"
              title={event.actorId}
            >
              {shortId(event.actorId)}
            </span>
          </>
        )}
      </span>
      {event.actorId && (
        <CopyIdButton value={event.actorId} label="user ID" compact />
      )}
    </span>
  );
}

function TimelineEntry({
  event,
  members,
  root,
}: {
  event: TimelineEvent;
  members?: readonly Member[];
  root?: string;
}) {
  const Icon = eventIcons[event.eventType] ?? Activity;
  const isNote = event.eventType === "NOTE_ADDED";
  const isResolved = event.eventType === "INCIDENT_RESOLVED";
  const hasLinkDetails =
    event.actorType === "SYSTEM" && event.eventType === "ALERT_LINKED";

  if (isNote) {
    return (
      <li className="relative min-w-0 pl-10">
        <span className="absolute top-2.5 left-0 z-10 grid size-7 place-items-center rounded-full border border-border bg-background text-muted-foreground">
          <Icon aria-hidden="true" className="size-3.5" />
        </span>
        <article className="min-w-0 overflow-hidden rounded-lg border border-border bg-card">
          <header className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-3.5 py-2 text-xs">
            <div className="flex min-w-0 flex-wrap items-center gap-1.5">
              <ActorLabel event={event} members={members} />
              <span className="text-muted-foreground">added a note</span>
            </div>
            <span className="shrink-0 text-muted-foreground tabular-nums">
              <CheckedAt value={event.occurredAt} />
            </span>
          </header>
          <p className="px-3.5 py-3 text-sm leading-6 wrap-anywhere whitespace-pre-wrap text-foreground">
            {event.message}
          </p>
        </article>
      </li>
    );
  }

  return (
    <li className="relative min-w-0 pl-10">
      <span
        className={cn(
          "absolute top-0.5 left-0 z-10 grid size-7 place-items-center rounded-full border",
          isResolved
            ? "border-success bg-success text-success-foreground"
            : "border-border bg-background text-muted-foreground",
        )}
      >
        <Icon aria-hidden="true" className="size-3.5" />
      </span>
      <div className="min-w-0 space-y-1 py-1">
        <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-0.5">
          <div className="flex min-w-0 flex-wrap items-center gap-x-1.5 gap-y-0.5 text-sm">
            <h3 className="font-medium text-foreground">
              {events[event.eventType]}
            </h3>
            <span aria-hidden="true" className="text-xs text-border">
              ·
            </span>
            <span className="text-xs">
              <ActorLabel event={event} members={members} />
            </span>
          </div>
          <span className="shrink-0 text-xs text-muted-foreground tabular-nums">
            <CheckedAt value={event.occurredAt} />
          </span>
        </div>
        {hasLinkDetails ? (
          <details className="group pt-0.5 text-sm">
            <summary className="inline-flex w-fit cursor-pointer list-none items-center gap-1 rounded-sm text-xs text-muted-foreground hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring [&::-webkit-details-marker]:hidden">
              <ChevronRight
                aria-hidden="true"
                className="size-3.5 transition-transform group-open:rotate-90"
              />
              Association details
            </summary>
            <div className="mt-1.5 border-l border-border pl-3">
              <TimelineMessage event={event} root={root} />
            </div>
          </details>
        ) : (
          <TimelineMessage event={event} root={root} />
        )}
      </div>
    </li>
  );
}

function IncidentDetailsRail({
  incident,
  members,
  root,
}: {
  incident: Incident;
  members?: readonly Member[];
  root?: string;
}) {
  const assignee = resolveMember(members, incident.assignedTo);
  const detailsHref = root ? `${root}/incidents/${incident.id}` : undefined;

  return (
    <section aria-labelledby="incident-context-heading" className="space-y-4">
      <div className="flex items-center justify-between gap-2">
        <h2
          id="incident-context-heading"
          className="text-sm font-medium text-foreground"
        >
          Details
        </h2>
        {detailsHref && (
          <Link
            href={detailsHref}
            className="text-xs text-muted-foreground hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring"
          >
            Overview
          </Link>
        )}
      </div>
      <dl className="space-y-2.5 text-xs">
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
        {incident.resolvedAt && (
          <div className="flex items-center justify-between gap-3">
            <dt className="text-muted-foreground">Resolved</dt>
            <dd className="text-foreground tabular-nums">
              <CheckedAt value={incident.resolvedAt} />
            </dd>
          </div>
        )}
        <div className="flex items-center justify-between gap-3">
          <dt className="text-muted-foreground">Updated</dt>
          <dd className="text-foreground tabular-nums">
            <CheckedAt value={incident.updatedAt} />
          </dd>
        </div>
      </dl>

      {(incident.resolutionSummary || incident.rootCause) && (
        <div className="space-y-3 border-t border-border pt-4">
          {incident.resolutionSummary && (
            <div className="space-y-1">
              <p className="text-xs font-medium text-muted-foreground">
                Resolution summary
              </p>
              <p className="line-clamp-5 text-xs leading-5 whitespace-pre-wrap break-words text-foreground">
                {incident.resolutionSummary}
              </p>
            </div>
          )}
          {incident.rootCause && (
            <div className="space-y-1">
              <p className="text-xs font-medium text-muted-foreground">
                Root cause
              </p>
              <p className="line-clamp-4 text-xs leading-5 whitespace-pre-wrap break-words text-foreground">
                {incident.rootCause}
              </p>
            </div>
          )}
        </div>
      )}
    </section>
  );
}

const filterOptions: { key: TimelineFilter; label: string }[] = [
  { key: "ALL", label: "All" },
  { key: "NOTES", label: "Notes" },
  { key: "STATUS", label: "Status" },
  { key: "ALERTS", label: "Alerts" },
];

export function IncidentTimeline({
  id,
  role,
  status,
  state,
  onPageChange,
  incident,
  members,
  root,
}: HistoryProps<TimelineEvent>) {
  const canAddNote = permissions(role, status).note;
  const hasRail = !!incident;
  const [filter, setFilter] = useState<TimelineFilter>("ALL");
  const [reversed, setReversed] = useState(false);

  const items = useMemo(
    () => (state.status === "ready" ? state.data.items : []),
    [state],
  );
  const counts = useMemo(() => {
    const result = { ALL: items.length, NOTES: 0, STATUS: 0, ALERTS: 0 };
    for (const item of items) {
      const group = eventFilterGroup[item.eventType];
      if (group === "NOTES") result.NOTES++;
      else if (group === "STATUS") result.STATUS++;
      else if (group === "ALERTS") result.ALERTS++;
    }
    return result;
  }, [items]);

  const visibleItems = useMemo(() => {
    const filtered =
      filter === "ALL"
        ? items
        : items.filter((item) => eventFilterGroup[item.eventType] === filter);
    return reversed ? [...filtered].reverse() : filtered;
  }, [filter, items, reversed]);

  return (
    <div
      className={cn(
        "min-w-0 items-start gap-8",
        hasRail ? "grid xl:grid-cols-[minmax(0,1fr)_18rem]" : "max-w-4xl",
      )}
    >
      <div className="min-w-0 space-y-6">
        {incident && <LifecycleRail incident={incident} />}

        <section
          className="min-w-0 space-y-5"
          aria-labelledby="incident-timeline-title"
        >
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-x-5 gap-y-2">
              <h2 id="incident-timeline-title" className="text-base font-semibold">
                Timeline
              </h2>
              {state.status === "ready" && items.length > 0 && (
                <div
                  role="group"
                  aria-label="Filter timeline events"
                  className="flex flex-wrap items-center gap-1"
                >
                  {filterOptions.map((option) => {
                    const active = filter === option.key;
                    return (
                      <button
                        key={option.key}
                        type="button"
                        aria-pressed={active}
                        onClick={() => setFilter(option.key)}
                        className={cn(
                          "inline-flex h-7 items-center gap-1.5 rounded-md px-2.5 text-xs font-medium transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring",
                          active
                            ? "bg-secondary text-foreground"
                            : "text-muted-foreground hover:bg-muted hover:text-muted-surface-foreground",
                        )}
                      >
                        <span>{option.label}</span>
                        <span
                          className={cn(
                            "text-[11px] tabular-nums",
                            active ? "text-muted-surface-foreground" : "text-muted-foreground",
                          )}
                        >
                          {counts[option.key]}
                        </span>
                      </button>
                    );
                  })}
                </div>
              )}
            </div>

            <div className="flex flex-wrap items-center gap-3">
              {state.status === "ready" && items.length > 1 && (
                <button
                  type="button"
                  onClick={() => setReversed((prev) => !prev)}
                  title={
                    state.data.page > 0 || state.data.hasNext
                      ? "Reorders events on the current page"
                      : "Reverse timeline order"
                  }
                  className="inline-flex items-center gap-1.5 rounded-sm text-xs text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring"
                >
                  <ArrowUpDown aria-hidden="true" className="size-3.5" />
                  <span>{reversed ? "Reversed" : "Chronological"}</span>
                </button>
              )}
              {canAddNote && (
                <InvestigationNote target={id ? { id, status } : undefined} />
              )}
            </div>
          </div>

          <SettingsList label="timeline" state={state}>
            {({ page, hasNext }) => (
              <>
                {visibleItems.length ? (
                  <ol
                    role="list"
                    className="relative space-y-5 before:absolute before:inset-y-4 before:left-[13px] before:border-l before:border-border"
                  >
                    {visibleItems.map((event) => (
                      <TimelineEntry
                        key={event.id}
                        event={event}
                        members={members}
                        root={root}
                      />
                    ))}
                  </ol>
                ) : items.length > 0 ? (
                  <div className="space-y-2 py-4">
                    <p className="text-sm text-muted-foreground">
                      No matching events on this page.
                    </p>
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      onClick={() => setFilter("ALL")}
                    >
                      Show all events
                    </Button>
                  </div>
                ) : (
                  <p className="text-sm text-muted-foreground">
                    No events recorded.
                  </p>
                )}
                {(page > 0 || hasNext) && (
                  <PageControls
                    label="Timeline pagination"
                    page={page}
                    hasNext={hasNext && page < 1000}
                    onPageChange={onPageChange}
                  />
                )}
              </>
            )}
          </SettingsList>
        </section>
      </div>

      {hasRail && incident && (
        <aside
          aria-label="Incident details"
          className="min-w-0 border-t border-border pt-6 xl:sticky xl:top-32 xl:border-t-0 xl:border-l xl:pt-0 xl:pl-6"
        >
          <IncidentDetailsRail
            incident={incident}
            members={members}
            root={root}
          />
        </aside>
      )}
    </div>
  );
}

export function IncidentAlerts({
  id,
  role,
  status,
  state,
  root,
  onPageChange,
}: HistoryProps<AlertReference> & { root: string }) {
  return (
    <section className="space-y-5">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-lg font-semibold">Associated alerts</h2>
        {permissions(role, status).change && (
          <AssociateAlert target={id ? { id, status } : undefined} />
        )}
      </header>
      <PagedTable
        state={state}
        label="associated alerts"
        columns={["Alert ID", "Service ID", "Linked", "Linked by"]}
        empty="No alerts associated."
        onPageChange={onPageChange}
      >
        {(link) => (
          <>
            <TableCell>
              <span className="inline-flex items-center gap-1.5">
                <Link
                  className="font-mono text-xs underline underline-offset-4"
                  href={root + "/alerts/" + link.alertId}
                >
                  {link.alertId}
                </Link>
                <CopyIdButton value={link.alertId} label="alert ID" compact />
              </span>
            </TableCell>
            <TableCell className="font-mono text-xs">{link.serviceId}</TableCell>
            <TableCell>
              <CheckedAt value={link.linkedAt} />
            </TableCell>
            <TableCell>{link.linkedBy ?? "System"}</TableCell>
          </>
        )}
      </PagedTable>
    </section>
  );
}

export function Timeline() {
  const { slug, role } = useWorkspace();
  const incident = useIncident();
  const { enabled } = useMonitoringScope();
  const membersQuery = useWorkspaceMembers(enabled);
  const [page, setPage] = useState(0);
  return (
    <IncidentTimeline
      id={incident.id}
      role={role}
      status={incident.status}
      incident={incident}
      members={membersQuery.data}
      root={workspacePath(slug)}
      state={useTimeline(incident.id, page)}
      onPageChange={setPage}
    />
  );
}

export function AssociatedAlerts() {
  const { slug, role } = useWorkspace();
  const { id, status } = useIncident();
  const [page, setPage] = useState(0);
  return (
    <IncidentAlerts
      root={workspacePath(slug)}
      id={id}
      role={role}
      status={status}
      state={useAssociations(id, page)}
      onPageChange={setPage}
    />
  );
}
