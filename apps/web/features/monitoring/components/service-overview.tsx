"use client";

import { CartesianGrid, Line, LineChart, XAxis, YAxis } from "recharts";
import { SettingsList, type SettingsData } from "@/components/layouts/settings/settings-controls";
import { SettingsSection } from "@/components/layouts/settings/settings-section";
import { ChartContainer, ChartTooltip, ChartTooltipContent, type ChartConfig } from "@/components/ui/chart";
import { Empty, EmptyHeader, EmptyTitle } from "@/components/ui/empty";
import { environmentLabels, formatLatency, serviceTypeLabels } from "../presentation";
import type { HealthConfiguration, HealthObservation, Service, ServiceHealth } from "../types/contracts";
import { CheckedAt, HealthStatusBadge } from "./health-status";
import { queryView, useHealthHistory, useServiceDetailContext } from "../hooks/use-monitoring";

type Props = {
  service: SettingsData<Service>;
  health: SettingsData<ServiceHealth>;
  configuration: SettingsData<HealthConfiguration | null>;
  observations: SettingsData<readonly HealthObservation[]>;
};

const latencyConfig = { ms: { label: "Response time (ms)", color: "var(--color-primary)" } } satisfies ChartConfig;
const axisDate = new Intl.DateTimeFormat("en-GB", {
  month: "short", day: "numeric", hour: "2-digit", minute: "2-digit", timeZone: "UTC",
});

function formatAxisTime(value: unknown, suffix = "") {
  if (value === null || value === undefined || value === "") return "";
  const timestamp = typeof value === "number" ? value : Number(value);
  return Number.isFinite(timestamp) ? axisDate.format(timestamp) + suffix : "";
}

export function responseTimePoints(observations: readonly HealthObservation[]) {
  return observations.filter(({ outcomeKind }) => outcomeKind === "SUCCESS" || outcomeKind === "TARGET_FAILURE")
    .map(({ checkedAt, responseTimeMs }) => ({ time: Date.parse(checkedAt), ms: responseTimeMs }))
    .filter(({ time }) => Number.isFinite(time))
    .sort((first, second) => first.time - second.time);
}

export function ResponseTimeChart({ observations }: { observations: readonly HealthObservation[] }) {
  const points = responseTimePoints(observations);
  if (!points.some(({ ms }) => ms !== null)) {
    return <Empty className="min-h-28 border border-border">
      <EmptyHeader><EmptyTitle>No response times to plot</EmptyTitle></EmptyHeader>
    </Empty>;
  }
  return (
    <ChartContainer config={latencyConfig} className="h-56 w-full" role="group" aria-label="Target response time in milliseconds, timestamps in UTC">
      <LineChart accessibilityLayer data={points} margin={{ left: 8, right: 12 }}>
        <CartesianGrid vertical={false} />
        <XAxis dataKey="time" type="number" domain={["dataMin", "dataMax"]} minTickGap={36}
          tickFormatter={(time) => formatAxisTime(time)} tickLine={false} axisLine={false} />
        <YAxis unit=" ms" width={62} tickLine={false} axisLine={false} />
        <ChartTooltip content={<ChartTooltipContent labelFormatter={(time) => formatAxisTime(time, " UTC")} />} />
        <Line dataKey="ms" stroke="var(--color-ms)" strokeWidth={2} dot={{ r: 2 }} isAnimationActive={false} />
      </LineChart>
    </ChartContainer>
  );
}

export function ServiceOverview({ service, health, configuration, observations }: Props) {
  const current = health.status === "ready" ? health.data : undefined;
  return (
    <div className="divide-y divide-border">
      <SettingsSection id="current-health" title="Current health">
        <dl className="grid gap-4 sm:grid-cols-3">
          <div><dt className="text-sm text-muted-foreground">Status</dt>
            <dd className="mt-1 text-sm">{current ? <HealthStatusBadge status={current.status} /> : "Unavailable"}</dd></div>
          <div><dt className="text-sm text-muted-foreground">Latest response time</dt>
            <dd className="mt-1 text-sm font-medium tabular-nums">{formatLatency(current?.lastResponseTimeMs)}</dd></div>
          <div><dt className="text-sm text-muted-foreground">Last checked</dt>
            <dd className="mt-1 text-sm"><CheckedAt value={current?.lastCheckedAt} /></dd></div>
          {current && <>
            <div><dt className="text-sm text-muted-foreground">Last successful check</dt>
              <dd className="mt-1 text-sm"><CheckedAt value={current.lastSuccessAt} /></dd></div>
            <div><dt className="text-sm text-muted-foreground">Last failed check</dt>
              <dd className="mt-1 text-sm"><CheckedAt value={current.lastFailureAt} /></dd></div>
            <div><dt className="text-sm text-muted-foreground">Consecutive checks</dt>
              <dd className="mt-1 text-sm">{current.consecutiveFailures} failed · {current.consecutiveSuccesses} successful</dd></div>
          </>}
        </dl>
        {(health.status === "error" || health.status === "loading") && (
          <div className="mt-4"><SettingsList state={health} label="current health">{() => null}</SettingsList></div>
        )}
      </SettingsSection>
      <SettingsSection id="response-time" title="Response time">
        <SettingsList state={observations} label="response times">
          {(data) => <div className="space-y-3">
            {data.length > 0 && <p className="text-sm text-muted-foreground">Up to 50 recent checks from the last 30 days.</p>}
            <ResponseTimeChart observations={data} />
          </div>}
        </SettingsList>
      </SettingsSection>
      <SettingsSection id="service-information" title="Service information">
        <SettingsList state={service} label="service details">
          {(data) => <dl className="grid gap-4 text-sm sm:grid-cols-2">
            <div><dt className="text-muted-foreground">Slug</dt><dd className="mt-1 break-all">{data.slug}</dd></div>
            <div><dt className="text-muted-foreground">Environment</dt><dd className="mt-1">{environmentLabels[data.environment]}</dd></div>
            <div><dt className="text-muted-foreground">Type</dt><dd className="mt-1">{serviceTypeLabels[data.serviceType]}</dd></div>
            <div><dt className="text-muted-foreground">Base URL</dt><dd className="mt-1 break-all">{data.baseUrl ?? "Unavailable"}</dd></div>
            {data.description && <div className="sm:col-span-2"><dt className="text-muted-foreground">Description</dt>
              <dd className="mt-1 break-words whitespace-pre-wrap">{data.description}</dd></div>}
          </dl>}
        </SettingsList>
      </SettingsSection>
      <SettingsSection id="health-endpoint" title="Health endpoint">
        <SettingsList state={configuration} label="health check configuration">
          {(check) => check ? <dl className="space-y-3 text-sm">
            <div><dt className="text-muted-foreground">Monitoring</dt><dd className="mt-1">{check.enabled ? "Enabled" : "Paused"}</dd></div>
            <div><dt className="text-muted-foreground">Endpoint</dt>
              <dd className="mt-1 break-all"><span className="font-mono">{check.method}</span> {check.endpointUrl}</dd></div>
          </dl> : <p className="text-sm text-muted-foreground">No health check configured.</p>}
        </SettingsList>
      </SettingsSection>
    </div>
  );
}

export function ServiceOverviewPage() {
  const detail = useServiceDetailContext();
  const history = useHealthHistory(detail.id, { page: 0, size: 50 },
    detail.serviceQuery.data?.active !== false, detail.available);
  const historyView = queryView(history);
  return <ServiceOverview service={queryView(detail.serviceQuery)} health={queryView(detail.health)}
    configuration={queryView(detail.configuration)}
    observations={historyView.status === "ready" ? { status: "ready", data: historyView.data.items } : historyView} />;
}
