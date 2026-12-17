"use client";

import { useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { toast } from "sonner";
import { SettingsConfirmation, SettingsList, type SettingsData } from "@/components/layouts/settings/settings-controls";
import { SettingsSection } from "@/components/layouts/settings/settings-section";
import { Button } from "@/components/ui/button";
import { FieldError } from "@/components/ui/field";
import type { Organization } from "@/features/organizations/types/contracts";
import { useWorkspace } from "@/features/organizations/workspace-context";
import { workspacePath } from "@/features/organizations/workspace-route";
import { assertApiScope } from "@/lib/api/client";
import { SessionScopeError, toApiError } from "@/lib/api/errors";
import { queryView, useMonitoringMutation, useServiceDetailContext } from "../hooks/use-monitoring";
import { servicePatch } from "../inputs";
import { monitoringPermissions } from "../presentation";
import { healthDefaults, type HealthConfigurationInput } from "../schemas/service";
import type { HealthConfiguration, Service, ServiceHealth } from "../types/contracts";
import type { ServiceUpdate } from "../api/services";
import { HealthConfigurationFields, ServiceFields, useHealthForm, useServiceForm } from "./service-fields";

export type MonitoringAction = (action: "pause" | "resume" | "deactivate") => Promise<void>;

export function useServiceActions(id: string): MonitoringAction {
  const actions = useMonitoringMutation();
  return async (action) => {
    await actions.mutateAsync({ kind: action, id });
    assertApiScope(actions.scope.auth);
    const message = { pause: "Monitoring paused.", resume: "Monitoring resumed.", deactivate: "Service deactivated." };
    toast.success(message[action], { id: `monitoring-${action}-${id}` });
  };
}

export function MonitoringControls({ configuration, health, active, onAction }: {
  configuration: SettingsData<HealthConfiguration | null>;
  health?: SettingsData<ServiceHealth>;
  active?: boolean;
  onAction?: MonitoringAction;
}) {
  const check = configuration.status === "ready" ? configuration.data : undefined;
  const current = health?.status === "ready" ? health.data : undefined;
  if (!active || configuration.status !== "ready" || !current) {
    return (
      <div className="flex flex-wrap gap-2">
        <Button type="button" className="h-10" variant="outline" disabled>Pause monitoring</Button>
        <Button type="button" className="h-10" variant="outline" disabled>Resume monitoring</Button>
      </div>
    );
  }
  const paused = current.status === "PAUSED" || check?.enabled === false;
  if (paused && !check) return <p className="text-sm text-muted-foreground">Configure a health check before resuming monitoring.</p>;
  return paused
    ? <SettingsConfirmation action="Resume monitoring" description="Scheduled checks will start again."
      onConfirm={onAction ? () => onAction("resume") : undefined} />
    : <SettingsConfirmation action="Pause monitoring" description="Scheduled checks will stop until monitoring is resumed."
      onConfirm={onAction ? () => onAction("pause") : undefined} />;
}

function GeneralForm({ state, manage, save }: {
  state: SettingsData<Service>; manage: boolean; save?: (values: ServiceUpdate) => Promise<Service | undefined>;
}) {
  const details = state.status === "ready" ? state.data : undefined;
  const values = useMemo(() => details ? {
    name: details.name, slug: details.slug, description: details.description ?? "",
    baseUrl: details.baseUrl ?? "", environment: details.environment, serviceType: details.serviceType,
  } : { name: "", slug: "", description: "", baseUrl: "" }, [details]);
  const form = useServiceForm(values);
  const { reset, formState: { isDirty, dirtyFields, isSubmitting } } = form;
  const locked = useRef(false);
  const [error, setError] = useState("");
  const editable = manage && !!details?.active;
  useEffect(() => { if (!isDirty && !locked.current) reset(values); }, [isDirty, reset, values]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!editable || !save || locked.current || !isDirty) return;
    locked.current = true;
    setError("");
    try {
      await form.handleSubmit(async (input) => {
        try {
          const updated = await save(servicePatch(input, dirtyFields));
          if (updated) reset({ ...updated, description: updated.description ?? "", baseUrl: updated.baseUrl ?? "" });
        } catch (failure) {
          const problem = toApiError(failure);
          if (problem.fields.slug) form.setError("slug", { message: problem.fields.slug });
          else if (!(failure instanceof SessionScopeError)) setError(problem.message);
        }
      })(event);
    } finally { locked.current = false; }
  }

  return (
    <form noValidate onSubmit={submit} className="space-y-4">
      <SettingsList state={state} label="service settings">{() => null}</SettingsList>
      <ServiceFields label="General information" disabled={!editable || isSubmitting} form={form} />
      {error && <FieldError role="alert">{error}</FieldError>}
      {manage && <Button type="submit" className="h-10 px-4" disabled={!editable || !save || !isDirty || isSubmitting}>
        {isSubmitting ? "Saving…" : "Save changes"}
      </Button>}
    </form>
  );
}

function ConfigurationForm({ state, manage, active, save }: {
  state: SettingsData<HealthConfiguration | null>; manage: boolean; active?: boolean;
  save?: (values: HealthConfigurationInput) => Promise<void>;
}) {
  const loaded = state.status === "ready";
  const configured = loaded ? state.data : null;
  const values = useMemo(() => configured ?? (loaded && manage && active ? healthDefaults : { endpointUrl: "" }),
    [configured, loaded, manage, active]);
  const form = useHealthForm(values);
  const { reset, formState: { isDirty, isSubmitting } } = form;
  const locked = useRef(false);
  const [error, setError] = useState("");
  const editable = manage && active && state.status === "ready";
  useEffect(() => { if (!isDirty && !locked.current) reset(values); }, [isDirty, reset, values]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!editable || !save || locked.current || !isDirty) return;
    locked.current = true;
    setError("");
    try {
      await form.handleSubmit(async (input) => {
        try {
          await save(input);
          reset(input);
        } catch (failure) {
          if (!(failure instanceof SessionScopeError)) setError(toApiError(failure).message);
        }
      })(event);
    } finally { locked.current = false; }
  }

  return (
    <form noValidate onSubmit={submit} className="space-y-4">
      <SettingsList state={state} label="health check configuration">
        {(data) => data ? null : <p className="text-sm text-muted-foreground">No health check configured.</p>}
      </SettingsList>
      <HealthConfigurationFields label="Health check configuration" form={form} disabled={!editable || isSubmitting} />
      {error && <FieldError role="alert">{error}</FieldError>}
      {manage && <Button type="submit" className="h-10 px-4" disabled={!editable || !save || !isDirty || isSubmitting}>
        {isSubmitting ? "Saving…" : "Save health check"}
      </Button>}
    </form>
  );
}

export function ServiceSettings({ role, service, configuration, health, saveDetails, saveCheck, onAction }: {
  role: Organization["role"];
  service: SettingsData<Service>;
  configuration: SettingsData<HealthConfiguration | null>;
  health?: SettingsData<ServiceHealth>;
  saveDetails?: (values: ServiceUpdate) => Promise<Service | undefined>;
  saveCheck?: (values: HealthConfigurationInput) => Promise<void>;
  onAction?: MonitoringAction;
}) {
  const permissions = monitoringPermissions(role);
  const details = service.status === "ready" ? service.data : undefined;
  return (
    <div className="divide-y divide-border">
      <SettingsSection id="service-general" title="General information">
        <GeneralForm state={service} manage={permissions.manage} save={saveDetails} />
      </SettingsSection>
      <SettingsSection id="service-check-settings" title="Health check configuration">
        <ConfigurationForm state={configuration} manage={permissions.manage} active={details?.active} save={saveCheck} />
      </SettingsSection>
      {permissions.manage && <SettingsSection id="service-monitoring-management" title="Monitoring management">
        <MonitoringControls configuration={configuration} health={health} active={details?.active} onAction={onAction} />
      </SettingsSection>}
      {permissions.deactivate && <SettingsSection id="service-deactivation" title="Danger zone">
        <div className="space-y-3">
          <p className="text-sm text-muted-foreground">Deactivation stops monitoring and preserves stored history.</p>
          <SettingsConfirmation action="Deactivate service" description="Monitoring stops and stored history remains available."
            destructive disabled={details?.active === false}
            onConfirm={details?.active && onAction ? () => onAction("deactivate") : undefined} />
        </div>
      </SettingsSection>}
    </div>
  );
}

export function ServiceSettingsPage() {
  const { slug, role } = useWorkspace();
  const detail = useServiceDetailContext();
  const mutations = useMonitoringMutation();
  const action = useServiceActions(detail.id);
  const router = useRouter();
  return <ServiceSettings role={role} service={queryView(detail.serviceQuery)} configuration={queryView(detail.configuration)}
    health={queryView(detail.health)}
    saveDetails={async (values) => {
      if (!Object.keys(values).length) return;
      const updated = await mutations.mutateAsync({ kind: "update", id: detail.id, values });
      assertApiScope(mutations.scope.auth);
      toast.success("Changes saved.", { id: `monitoring-update-${detail.id}` });
      return updated;
    }}
    saveCheck={async (values) => {
      await mutations.mutateAsync({ kind: "configure", id: detail.id, values });
      assertApiScope(mutations.scope.auth);
      toast.success("Health check saved.", { id: `monitoring-configure-${detail.id}` });
    }}
    onAction={async (kind) => {
      await action(kind);
      assertApiScope(mutations.scope.auth);
      if (kind === "deactivate") router.replace(workspacePath(slug) + "/services");
    }} />;
}
