"use client";

import { useState, type ReactNode } from "react";
import { SettingsList, SettingsTable, type SettingsData } from "@/components/layouts/settings/settings-controls";
import { Empty, EmptyHeader, EmptyTitle } from "@/components/ui/empty";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { checkErrorLabels, formatLatency } from "../presentation";
import type { HealthObservation, HistoryDates, PageSlice } from "../types/contracts";
import { CheckedAt, OutcomeBadge } from "./health-status";
import { PageControls } from "@/components/shared/page-controls";
import { historyDateError, historyParams, maxPage } from "../inputs";
import { queryView, useHealthHistory, useServiceDetailContext } from "../hooks/use-monitoring";

const historyColumns = ["Checked at", "Outcome", "HTTP status", "Response time", "Error"];

export function HealthHistory({ state, onRangeChange, onPageChange }: {
  state: SettingsData<PageSlice<HealthObservation>>;
  onRangeChange?: (dates: HistoryDates) => void;
  onPageChange?: (page: number) => void;
}) {
  const [dates, setDates] = useState({ from: "", to: "" });
  const [dateError, setDateError] = useState("");
  const page = state.status === "ready" ? state.data : undefined;
  function changeDates(next: HistoryDates) {
    setDates(next);
    const error = historyDateError(next);
    setDateError(error);
    if (!error) onRangeChange?.(next);
  }
  const messageRow = (content: ReactNode) => (
    <TableRow><TableCell colSpan={historyColumns.length} className="h-28 whitespace-normal">{content}</TableCell></TableRow>
  );
  return (
    <section aria-labelledby="history-heading" className="min-w-0 space-y-4">
      <h2 id="history-heading" className="text-base font-semibold">Health History</h2>
      <div className="grid max-w-lg gap-4 sm:grid-cols-2">
        <Field>
          <FieldLabel htmlFor="history-start">From (UTC)</FieldLabel>
          <Input id="history-start" type="date" min="1970-01-01" max="9999-12-31" value={dates.from}
            aria-describedby={dateError ? "history-range-error" : undefined} aria-invalid={!!dateError}
            className="h-10" onChange={(event) => changeDates({ ...dates, from: event.target.value })} />
        </Field>
        <Field>
          <FieldLabel htmlFor="history-end">To (UTC)</FieldLabel>
          <Input id="history-end" type="date" min="1970-01-01" max="9999-12-31" value={dates.to}
            aria-describedby={dateError ? "history-range-error" : undefined} aria-invalid={!!dateError}
            className="h-10" onChange={(event) => changeDates({ ...dates, to: event.target.value })} />
        </Field>
        {dateError && <FieldError id="history-range-error" className="sm:col-span-2">{dateError}</FieldError>}
      </div>
      <SettingsTable>
        <caption className="sr-only">Health observations</caption>
        <TableHeader><TableRow>
          {historyColumns.map((label) => <TableHead key={label} scope="col">{label}</TableHead>)}
        </TableRow></TableHeader>
        <TableBody>
          <SettingsList state={state} label="health history" renderState={messageRow}>
            {({ items }) => items.length === 0 ? messageRow(
              <Empty><EmptyHeader><EmptyTitle>{dates.from || dates.to ? "No observations in this range" : "No health observations yet"}</EmptyTitle></EmptyHeader></Empty>
            ) : items.map((item) => (
              <TableRow key={item.id}>
                <TableCell><CheckedAt value={item.checkedAt} /></TableCell>
                <TableCell><OutcomeBadge outcome={item.outcomeKind} /></TableCell>
                <TableCell className="tabular-nums">{item.statusCode ?? "Unavailable"}</TableCell>
                <TableCell className="tabular-nums">{formatLatency(item.responseTimeMs)}</TableCell>
                <TableCell>{item.errorType ? checkErrorLabels[item.errorType] : "None"}</TableCell>
              </TableRow>
            ))}
          </SettingsList>
        </TableBody>
      </SettingsTable>
      <PageControls label="Health history pages" page={page?.page} hasNext={page?.hasNext && page.page < maxPage}
        onPageChange={dateError ? undefined : onPageChange} />
    </section>
  );
}

export function HealthHistoryPage() {
  const [selection, setSelection] = useState({ dates: { from: "", to: "" }, page: 0 });
  const detail = useServiceDetailContext();
  const query = useHealthHistory(detail.id, historyParams(selection.dates, selection.page),
    detail.serviceQuery.data?.active !== false, detail.available);
  return <HealthHistory state={queryView(query)} onRangeChange={(dates) => setSelection({ dates, page: 0 })}
    onPageChange={query.isPlaceholderData ? undefined : (page) => setSelection((value) => ({ ...value, page }))} />;
}
