"use client";

import Link from "next/link";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { SettingsList, SettingsTable, type SettingsData } from "@/components/layouts/settings/settings-controls";
import { Button } from "@/components/ui/button";
import { Empty, EmptyHeader, EmptyTitle } from "@/components/ui/empty";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NativeSelect, NativeSelectOption } from "@/components/ui/native-select";
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import { environmentLabels, healthLabels, monitoringPermissions, serviceTypeLabels } from "../presentation";
import type { PageSlice, Service, ServiceFilters } from "../types/contracts";
import { PageControls } from "@/components/shared/page-controls";
import { RegisterService } from "./register-service";
import { monitoringKeys, queryView, useMonitoringScope, useServices } from "../hooks/use-monitoring";
import { maxPage, serviceParams } from "../inputs";

const initialFilters: ServiceFilters = { search: "", environment: "", serviceType: "", status: "" };

function FilterSelect<Key extends string>({ name, label, values, value, onChange }: {
  name: string;
  label: string;
  values: Record<Key, string>;
  value: Key | "";
  onChange: (value: Key | "") => void;
}) {
  return (
    <Field>
      <FieldLabel htmlFor={name}>{label}</FieldLabel>
      <NativeSelect id={name} value={value} className="w-full [&_select]:h-10"
        onChange={(event) => onChange(event.target.value as Key | "")}>
        <NativeSelectOption value="">All</NativeSelectOption>
        {Object.keys(values).map((key) => <NativeSelectOption key={key} value={key}>{values[key as Key]}</NativeSelectOption>)}
      </NativeSelect>
    </Field>
  );
}

export function ServiceList({ state, basePath, canManage, filters = initialFilters, onFiltersChange, onPageChange, onRecover }: {
  state: SettingsData<PageSlice<Service>>;
  basePath: string;
  canManage: boolean;
  filters?: ServiceFilters;
  onFiltersChange?: (filters: ServiceFilters) => void;
  onPageChange?: (page: number) => void;
  onRecover?: (slug: string) => void;
}) {
  const filtered = Object.values(filters).some((value) => value.trim().length > 0);
  const page = state.status === "ready" ? state.data : undefined;
  const columns = canManage ? 3 : 2;
  const changeFilters = (value: ServiceFilters) => onFiltersChange?.(value);
  const tableMessage = (content: ReactNode) => (
    <TableRow><TableCell colSpan={columns} className="h-28 whitespace-normal">{content}</TableCell></TableRow>
  );

  return (
    <section aria-labelledby="services-heading" className="min-w-0 space-y-6">
      <header className="flex flex-wrap items-center justify-between gap-4">
        <h1 id="services-heading" className="text-2xl font-semibold tracking-tight sm:text-3xl">Services</h1>
        {canManage && <RegisterService basePath={basePath} onRecover={onRecover} />}
      </header>
      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-[minmax(14rem,1.5fr)_repeat(3,minmax(8rem,1fr))]">
        <Field>
          <FieldLabel htmlFor="service-search">Search services</FieldLabel>
          <Input id="service-search" type="search" className="h-10" placeholder="Name or slug" maxLength={150}
            value={filters.search} onChange={(event) => changeFilters({ ...filters, search: event.target.value })} />
        </Field>
        <FilterSelect name="service-environment" label="Environment" values={environmentLabels} value={filters.environment}
          onChange={(environment) => changeFilters({ ...filters, environment })} />
        <FilterSelect name="service-type" label="Service type" values={serviceTypeLabels} value={filters.serviceType}
          onChange={(serviceType) => changeFilters({ ...filters, serviceType })} />
        <FilterSelect name="service-health" label="Health status" values={healthLabels} value={filters.status}
          onChange={(status) => changeFilters({ ...filters, status })} />
      </div>
      <SettingsTable>
        <caption className="sr-only">Services</caption>
        <TableHeader>
          <TableRow>
            <TableHead scope="col">Service</TableHead>
            <TableHead scope="col">Environment</TableHead>
            {canManage && <TableHead scope="col" className="text-right">Actions</TableHead>}
          </TableRow>
        </TableHeader>
        <TableBody>
          <SettingsList state={state} label="services" renderState={tableMessage}>
            {({ items }) => items.length === 0 ? tableMessage(
              <Empty className="gap-2 py-6">
                <EmptyHeader><EmptyTitle>{filtered ? "No matching services" : "No services registered"}</EmptyTitle></EmptyHeader>
                {filtered && <Button type="button" variant="outline" onClick={() => changeFilters(initialFilters)}>Clear filters</Button>}
              </Empty>
            ) : items.map((service) => {
              const href = `${basePath}/${encodeURIComponent(service.id)}`;
              return (
                <TableRow key={service.id}>
                  <TableCell className="min-w-36 whitespace-normal">
                    <Link className="rounded-sm font-medium break-words hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2" href={href}>{service.name}</Link>
                    <div className="mt-1 text-xs text-muted-foreground">{serviceTypeLabels[service.serviceType]}</div>
                  </TableCell>
                  <TableCell>{environmentLabels[service.environment]}</TableCell>
                  {canManage && <TableCell className="text-right">
                    <Button variant="ghost" nativeButton={false} render={<Link href={href + "/settings"} aria-label={`Settings for ${service.name}`} />}>Settings</Button>
                  </TableCell>}
                </TableRow>
              );
            })}
          </SettingsList>
        </TableBody>
      </SettingsTable>
      <PageControls label="Service pages" page={page?.page} hasNext={page?.hasNext && page.page < maxPage} onPageChange={onPageChange} />
    </section>
  );
}

export function ServicesPage() {
  const { slug, role, id } = useWorkspace();
  return <WorkspaceServices key={id + ":" + role} basePath={workspacePath(slug) + "/services"}
    canManage={monitoringPermissions(role).manage} />;
}

function WorkspaceServices({ basePath, canManage }: { basePath: string; canManage: boolean }) {
  const [filters, setFilters] = useState(initialFilters);
  const [selection, setSelection] = useState({ filters: initialFilters, page: 0 });
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const filtering = filters !== selection.filters;
  const query = useServices(serviceParams(selection.filters, selection.page), filtering);
  const { scope } = useMonitoringScope();
  const client = useQueryClient();
  useEffect(() => () => clearTimeout(timer.current), []);

  function apply(next: ServiceFilters) {
    clearTimeout(timer.current);
    setFilters(next);
    setSelection({ filters: next, page: 0 });
  }

  function change(next: ServiceFilters) {
    clearTimeout(timer.current);
    if (next.search.trim() === selection.filters.search.trim()) {
      apply(next);
      return;
    }
    setFilters(next);
    timer.current = setTimeout(() => apply(next), 300);
  }

  return <ServiceList state={filtering ? { status: "loading" } : queryView(query)} basePath={basePath}
    canManage={canManage} filters={filters} onFiltersChange={change}
    onPageChange={filtering || query.isPlaceholderData ? undefined : (page) => setSelection((current) => ({ ...current, page }))}
    onRecover={(slug) => {
      apply({ ...initialFilters, search: slug });
      void client.invalidateQueries({ queryKey: monitoringKeys(scope).lists });
    }} />;
}
