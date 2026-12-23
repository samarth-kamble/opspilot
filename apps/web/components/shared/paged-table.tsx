import type { ReactNode } from "react";
import { SettingsList, SettingsTable, type SettingsData } from "@/components/layouts/settings/settings-controls";
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { PageControls } from "./page-controls";

export type TablePage<T> = SettingsData<{ items: readonly T[]; page: number; size: number; hasNext: boolean }>;

export function PagedTable<T extends { id: string }>({ state, label, columns, empty, children, onPageChange }: {
  state: TablePage<T>;
  label: string;
  columns: string[];
  empty: ReactNode;
  children: (item: T) => ReactNode;
  onPageChange?: (page: number) => void;
}) {
  const page = state.status === "ready" ? state.data : undefined;
  const message = (content: ReactNode) => (
    <TableRow>
      <TableCell colSpan={columns.length} className="h-32 whitespace-normal">
        <div className="sticky left-4 flex w-fit max-w-[min(24rem,75vw)] flex-col items-start gap-2">{content}</div>
      </TableCell>
    </TableRow>
  );

  return (
    <div className="min-w-0 space-y-4">
      <SettingsTable>
        <caption className="sr-only">{label}</caption>
        <TableHeader><TableRow>
          {columns.map((column) => <TableHead scope="col" key={column}>{column}</TableHead>)}
        </TableRow></TableHeader>
        <TableBody>
          <SettingsList state={state} label={label} renderState={message}>
            {({ items }) => items.length ? items.map((item) => (
              <TableRow key={item.id}>{children(item)}</TableRow>
            )) : message(empty)}
          </SettingsList>
        </TableBody>
      </SettingsTable>
      <PageControls label={label + " pagination"} page={page?.page} hasNext={page?.hasNext && page.page < 1000}
        onPageChange={onPageChange} />
    </div>
  );
}
