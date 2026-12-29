"use client";

import Link from "next/link";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import {
  Box,
  Cpu,
  Database,
  Globe,
  Search,
  Server,
  Settings,
  X,
} from "lucide-react";
import { FilterSelect as ShadcnFilterSelect } from "@/components/shared/filter-select";
import { SettingsList, SettingsTable, type SettingsData } from "@/components/layouts/settings/settings-controls";
import { Button } from "@/components/ui/button";
import { Empty, EmptyHeader, EmptyTitle } from "@/components/ui/empty";
import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import { environmentLabels, healthLabels, monitoringPermissions, serviceTypeLabels } from "../presentation";
import type { PageSlice, Service, ServiceFilters, ServiceType } from "../types/contracts";
import { PageControls } from "@/components/shared/page-controls";
import { RegisterService } from "./register-service";
import { monitoringKeys, queryView, useMonitoringScope, useServices } from "../hooks/use-monitoring";
import { maxPage, serviceParams } from "../inputs";

const initialFilters: ServiceFilters = { search: "", environment: "", serviceType: "", status: "" };

const typeIcons: Record<ServiceType, typeof Server> = {
  HTTP_API: Server,
  WEB_APPLICATION: Globe,
  WORKER: Cpu,
  DATABASE: Database,
  OTHER: Box,
};

function FilterSelect<Key extends string>({ name, label, values, value, onChange }: {
  name: string;
  label: string;
  values: Record<Key, string>;
  value: Key | "";
  onChange: (value: Key | "") => void;
}) {
  return (
    <Field>
      <FieldLabel htmlFor={name} className="text-xs text-muted-foreground">{label}</FieldLabel>
      <ShadcnFilterSelect
        id={name}
        value={value}
        options={Object.keys(values).map((key) => ({ value: key, label: values[key as Key] }))}
        onChange={(next) => onChange(next as Key | "")}
      />
    </Field>
  );
}

function formatBaseUrl(url: string) {
  try {
    const parsed = new URL(url);
    return parsed.host + (parsed.pathname === "/" ? "" : parsed.pathname);
  } catch {
    return url;
  }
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
  const columns = canManage ? 5 : 4;
  const changeFilters = (value: ServiceFilters) => onFiltersChange?.(value);
  const tableMessage = (content: ReactNode) => (
    <TableRow><TableCell colSpan={columns} className="h-32 whitespace-normal">{content}</TableCell></TableRow>
  );

  return (
    <section aria-labelledby="services-heading" className="min-w-0 space-y-6">
      <header className="flex flex-wrap items-center justify-between gap-4 border-b border-border pb-5">
        <div className="flex flex-wrap items-baseline gap-3">
          <h1 id="services-heading" className="text-2xl font-semibold tracking-tight sm:text-3xl">Services</h1>
          {page && page.items.length > 0 && (
            <span className="text-sm text-muted-foreground tabular-nums">
              {page.items.length} {page.items.length === 1 ? "service" : "services"}
            </span>
          )}
        </div>
        {canManage && <RegisterService basePath={basePath} onRecover={onRecover} />}
      </header>

      <div className="flex flex-col gap-3">
        <div className="grid items-end gap-3 sm:grid-cols-2 xl:grid-cols-[minmax(15rem,1.6fr)_repeat(3,minmax(9rem,1fr))]">
          <Field>
            <FieldLabel htmlFor="service-search" className="text-xs text-muted-foreground">Search services</FieldLabel>
            <div className="relative">
              <Search aria-hidden="true" className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground" />
              <Input
                id="service-search"
                type="search"
                className="h-9 pl-9 text-sm"
                placeholder="Name or slug"
                maxLength={150}
                value={filters.search}
                onChange={(event) => changeFilters({ ...filters, search: event.target.value })}
              />
            </div>
          </Field>
          <FilterSelect name="service-environment" label="Environment" values={environmentLabels} value={filters.environment}
            onChange={(environment) => changeFilters({ ...filters, environment })} />
          <FilterSelect name="service-type" label="Service type" values={serviceTypeLabels} value={filters.serviceType}
            onChange={(serviceType) => changeFilters({ ...filters, serviceType })} />
          <FilterSelect name="service-health" label="Health status" values={healthLabels} value={filters.status}
            onChange={(status) => changeFilters({ ...filters, status })} />
        </div>
        {filtered && (
          <div className="flex justify-end">
            <button
              type="button"
              onClick={() => changeFilters(initialFilters)}
              className="inline-flex items-center gap-1 rounded-sm text-xs text-muted-foreground transition-colors hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring"
            >
              <X aria-hidden="true" className="size-3.5" />
              <span>Clear filters</span>
            </button>
          </div>
        )}
      </div>

      <SettingsTable>
        <caption className="sr-only">Services</caption>
        <TableHeader>
          <TableRow className="hover:bg-transparent">
            <TableHead scope="col" className="text-xs font-medium">Service</TableHead>
            <TableHead scope="col" className="text-xs font-medium">Type</TableHead>
            <TableHead scope="col" className="text-xs font-medium">Environment</TableHead>
            <TableHead scope="col" className="text-xs font-medium">Base URL</TableHead>
            {canManage && <TableHead scope="col" className="text-right text-xs font-medium">Actions</TableHead>}
          </TableRow>
        </TableHeader>
        <TableBody>
          <SettingsList state={state} label="services" renderState={tableMessage}>
            {({ items }) => items.length === 0 ? tableMessage(
              <Empty className="gap-2 py-6">
                <EmptyHeader><EmptyTitle>{filtered ? "No matching services" : "No services registered"}</EmptyTitle></EmptyHeader>
                {filtered && <Button type="button" variant="outline" size="sm" onClick={() => changeFilters(initialFilters)}>Clear filters</Button>}
              </Empty>
            ) : items.map((service) => {
              const href = `${basePath}/${encodeURIComponent(service.id)}`;
              const TypeIcon = typeIcons[service.serviceType] ?? Server;
              return (
                <TableRow key={service.id} className="group transition-colors">
                  <TableCell className="min-w-48 whitespace-normal">
                    <div className="flex items-center gap-3">
                      <span
                        aria-hidden="true"
                        className="grid size-8 shrink-0 place-items-center rounded-md border border-border bg-background text-muted-foreground"
                      >
                        <TypeIcon className="size-4" />
                      </span>
                      <div className="min-w-0">
                        <Link
                          href={href}
                          className="block truncate rounded-sm text-sm font-medium text-foreground underline-offset-4 transition-colors group-hover:underline focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2"
                        >
                          {service.name}
                        </Link>
                        <p className="truncate font-mono text-xs text-muted-foreground">
                          {service.slug}
                        </p>
                      </div>
                    </div>
                  </TableCell>
                  <TableCell className="text-sm text-muted-foreground">
                    {serviceTypeLabels[service.serviceType]}
                  </TableCell>
                  <TableCell>
                    <span className="inline-flex items-center rounded-md border border-border bg-muted px-2 py-0.5 text-xs font-medium text-muted-surface-foreground">
                      {environmentLabels[service.environment]}
                    </span>
                  </TableCell>
                  <TableCell className="max-w-56">
                    {service.baseUrl ? (
                      <span className="block truncate font-mono text-xs text-muted-foreground" title={service.baseUrl}>
                        {formatBaseUrl(service.baseUrl)}
                      </span>
                    ) : (
                      <span className="text-xs text-muted-foreground">Not set</span>
                    )}
                  </TableCell>
                  {canManage && (
                    <TableCell className="text-right">
                      <Button
                        variant="ghost"
                        size="sm"
                        nativeButton={false}
                        className="gap-1.5 text-muted-foreground hover:text-foreground"
                        render={<Link href={href + "/settings"} aria-label={`Settings for ${service.name}`} />}
                      >
                        <Settings aria-hidden="true" className="size-3.5" />
                        <span>Settings</span>
                      </Button>
                    </TableCell>
                  )}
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
