"use client";

import { type ReactNode, useId, useState, createContext, useContext } from "react";
import { Controller, useForm, useWatch } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import type { z } from "zod";
import { SettingsConfirmation, SettingsList } from "@/components/layouts/settings/settings-controls";
import { SettingsDialogContent, SettingsDialogFooter, SettingsDialogHeader } from "@/components/layouts/settings/settings-dialog";
import { FilterSelect, FormSelect } from "@/components/shared/filter-select";
import { Button } from "@/components/ui/button";
import { Dialog, DialogClose, DialogDescription, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { PageControls } from "@/components/shared/page-controls";
import { useWorkspaceMembers } from "@/features/organizations/hooks/use-management";
import { useMonitoringScope, queryView } from "@/features/monitoring/hooks/use-monitoring";
import { useAlerts } from "@/features/alerts/hooks";
import { cn } from "@/lib/utils";
import { toApiError } from "@/lib/api/errors";
import { useActions } from "./hooks";
import { conditions, type AlertFilters, severities } from "@/features/alerts/contracts";
import { associationSchema, createSchema, editSchema, eligible, noteSchema, resolutionSchema,
  severity, transitions, metadataPatch, type Incident, type Operation } from "./contracts";

type Save = (operation: Operation) => Promise<void>;
const SaveContext = createContext<Save | null>(null);

function ActionDialog({ action, children, primary, description, disabled, className = "h-10" }: {
  action: string; children: ReactNode; primary?: boolean; description?: string; disabled?: boolean; className?: string;
}) {
  const [open, setOpen] = useState(false);
  const [error, setError] = useState("");
  const actions = useActions();
  async function save(operation: Operation) {
    if (!actions || actions.busy) return;
    setError("");
    try {
      await actions.submit(operation);
      setOpen(false);
    } catch (failure) {
      setError(toApiError(failure).message);
    }
  }
  return <Dialog open={open} onOpenChange={next => {
    if (!actions?.busy) { setOpen(next); setError(""); }
  }}>
    <DialogTrigger disabled={disabled || actions?.busy} render={<Button variant={primary ? "default" : "outline"} className={className} />}>{action}</DialogTrigger>
    <SettingsDialogContent>
      <SettingsDialogHeader>
        <DialogTitle>{action}</DialogTitle>
        {description && <DialogDescription>{description}</DialogDescription>}
      </SettingsDialogHeader>
      {open && <SaveContext.Provider value={save}>
        {children}
      </SaveContext.Provider>}
      {error && <p role="alert" className="text-sm text-critical">{error}</p>}
    </SettingsDialogContent>
  </Dialog>;
}

function Footer({ label, disabled }: { label: string; disabled?: boolean }) {
  const actions = useActions();
  return <SettingsDialogFooter>
    <DialogClose disabled={actions?.busy} render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
    <Button type="submit" disabled={!actions || actions.busy || disabled}>{label}</Button>
  </SettingsDialogFooter>;
}

export function MetadataDialog({ incident }: { incident?: Incident }) {
  return <ActionDialog action={incident ? "Edit incident" : "Create incident"} primary={!incident}>
    <MetadataForm incident={incident} />
  </ActionDialog>;
}

export function MetadataForm({ incident }: { incident?: Incident }) {
  const id = useId();
  const save = useContext(SaveContext);
  // React Hook Form keeps this snapshot until the dialog closes, even while details poll.
  const { register, control, handleSubmit, formState: { errors, dirtyFields, isDirty } } = useForm<z.infer<typeof editSchema>>({
    resolver: zodResolver(incident ? editSchema : createSchema), mode: "onTouched",
    defaultValues: { title: incident?.title, severity: incident?.severity,
      description: incident?.description ?? "", rootCause: incident?.rootCause ?? "" },
  });
  return <form noValidate className="space-y-4" onSubmit={handleSubmit(values => save?.(incident
    ? { kind: "edit", target: incident, values: metadataPatch(values, dirtyFields) }
    : { kind: "create", values }))}>
    <Field>
      <FieldLabel htmlFor={id + "title"}>Title</FieldLabel>
      <Input id={id + "title"} required maxLength={200} {...register("title")} aria-invalid={!!errors.title} />
      <FieldError errors={[errors.title]} />
    </Field>
    <Field>
      <FieldLabel htmlFor={id + "severity"}>Severity</FieldLabel>
      <Controller
        name="severity"
        control={control}
        render={({ field }) => (
          <FormSelect
            id={id + "severity"}
            name={field.name}
            value={field.value}
            placeholder="Select severity"
            invalid={!!errors.severity}
            options={severity.options.map(key => ({ value: key, label: severities[key] }))}
            onChange={value => field.onChange(value)}
          />
        )}
      />
      <FieldError errors={[errors.severity]} />
    </Field>
    {(["description", "rootCause"] as const).map(key => (incident || key === "description") && <Field key={key}>
      <FieldLabel htmlFor={id + key}>{key === "description" ? "Description" : "Root cause"}</FieldLabel>
      <Textarea id={id + key} maxLength={4000} {...register(key)} aria-invalid={!!errors[key]} />
      <FieldError errors={[errors[key]]} />
    </Field>)}
    <Footer label={incident ? "Save changes" : "Create incident"} disabled={!!incident && !isDirty} />
  </form>;
}

function ResolutionForm({ incident }: { incident: Incident }) {
  const save = useContext(SaveContext);
  const { register, handleSubmit, formState: { errors, dirtyFields } } = useForm<z.infer<typeof resolutionSchema>>({
    resolver: zodResolver(resolutionSchema), mode: "onTouched", defaultValues: { rootCause: incident.rootCause ?? "" },
  });
  return <form className="space-y-4" noValidate onSubmit={handleSubmit(values => save?.({
    kind: "status", target: incident, next: "RESOLVED",
    resolution: { resolutionSummary: values.resolutionSummary, ...(dirtyFields.rootCause && { rootCause: values.rootCause }) },
  }))}>
    <Field>
      <FieldLabel htmlFor="summary">Resolution summary</FieldLabel>
      <Textarea id="summary" required maxLength={4000} {...register("resolutionSummary")} aria-invalid={!!errors.resolutionSummary} />
      <FieldError errors={[errors.resolutionSummary]} />
    </Field>
    <Field>
      <FieldLabel htmlFor="cause">Root cause (optional)</FieldLabel>
      <Textarea id="cause" maxLength={4000} {...register("rootCause")} aria-invalid={!!errors.rootCause} />
      <FieldError errors={[errors.rootCause]} />
    </Field>
    <Footer label="Resolve incident" />
  </form>;
}

export function Lifecycle({ incident }: { incident: Incident }) {
  const actions = useActions();
  return transitions[incident.status].map(next => next === "RESOLVED"
    ? <ActionDialog key={next} action="Resolve incident" description="Resolution is final. Only investigation notes can be added afterwards.">
        <ResolutionForm incident={incident} />
      </ActionDialog>
    : <SettingsConfirmation key={next} disabled={actions?.busy}
        onConfirm={actions ? () => actions.submit({ kind: "status", target: incident, next }) : undefined}
        action={next === "INVESTIGATING" ? "Start investigation" : "Mark mitigated"}
        description={next === "INVESTIGATING" ? "This incident cannot return to Open." : "After mitigation, the only remaining transition is resolution."} />);
}

function AssignmentForm({ incident }: { incident: Incident }) {
  const { enabled } = useMonitoringScope();
  const members = useWorkspaceMembers(enabled);
  const save = useContext(SaveContext);
  const [page, setPage] = useState(0);
  const [assignedTo, setAssignedTo] = useState("");
  return <SettingsList state={queryView(members, "member")} label="members">{roster => {
    const options = roster.filter(eligible);
    const visible = options.slice(page * 20, page * 20 + 20);
    const valid = visible.some(member => member.userId === assignedTo) && assignedTo !== incident.assignedTo;
    return <form className="space-y-4" onSubmit={event => {
      event.preventDefault();
      if (valid) void save?.({ kind: "assignment", target: incident, assignedTo });
    }}>
      <Field>
        <FieldLabel htmlFor="assignee">Engineer</FieldLabel>
        <FormSelect
          id="assignee"
          name="assignedTo"
          value={assignedTo}
          disabled={!visible.length}
          placeholder={visible.length ? "Select a member" : "No eligible members"}
          options={visible.map(member => ({
            value: member.userId,
            label: `${member.name} · ${member.email}`,
          }))}
          onChange={setAssignedTo}
        />
      </Field>
      {(page > 0 || options.length > 20) && <PageControls label="Member pagination" page={page}
        hasNext={(page + 1) * 20 < options.length} onPageChange={next => { setPage(next); setAssignedTo(""); }} />}
      <Footer label="Assign" disabled={!valid} />
    </form>;
  }}</SettingsList>;
}

export function Assignment({ incident }: { incident: Incident }) {
  const actions = useActions();
  return <>
    <ActionDialog action={incident.assignedTo ? "Reassign" : "Assign engineer"}>
      <AssignmentForm incident={incident} />
    </ActionDialog>
    {incident.assignedTo && <SettingsConfirmation action="Unassign" disabled={actions?.busy}
      onConfirm={actions ? () => actions.submit({ kind: "assignment", target: incident, assignedTo: null }) : undefined}
      description="Remove the current assignment without changing incident status?" />}
  </>;
}

function InvestigationNoteForm({ target }: { target: Pick<Incident, "id" | "status"> }) {
  const save = useContext(SaveContext);
  const actions = useActions();
  const { register, control, handleSubmit, formState: { errors, isSubmitting } } = useForm<z.infer<typeof noteSchema>>({
    resolver: zodResolver(noteSchema), mode: "onTouched", defaultValues: { message: "" },
  });
  const messageValue = useWatch({ control, name: "message", defaultValue: "" });
  const charCount = messageValue.length;
  const submitDisabled = !actions || actions.busy || isSubmitting;
  const submitNote = handleSubmit(values => save?.({ kind: "note", target, message: values.message }));
  return <form noValidate onSubmit={submitNote} className="space-y-4">
    <Field>
      <FieldLabel htmlFor="message">Note</FieldLabel>
      <Textarea
        id="message"
        required
        readOnly={isSubmitting}
        rows={5}
        maxLength={2000}
        placeholder="Write an update or finding…"
        {...register("message")}
        aria-invalid={!!errors.message}
        onKeyDown={event => {
          if ((event.metaKey || event.ctrlKey) && event.key === "Enter" && !submitDisabled) {
            event.preventDefault();
            void submitNote();
          }
        }}
        className="min-h-32 resize-y text-sm leading-6"
      />
      <div className="flex items-center justify-between gap-2">
        <FieldError errors={[errors.message]} />
        {charCount > 0 && (
          <span className={cn("ml-auto text-xs text-muted-foreground tabular-nums", charCount >= 1800 && "text-warning")}>
            {charCount} / 2000
          </span>
        )}
      </div>
    </Field>
    <Footer label="Add note" disabled={isSubmitting} />
  </form>;
}

export function InvestigationNote({ target }: { target?: Pick<Incident, "id" | "status"> }) {
  const actions = useActions();
  return <ActionDialog action="Add note" primary disabled={!target || !actions} className="h-9 px-3.5 text-sm">
    {target && <InvestigationNoteForm target={target} />}
  </ActionDialog>;
}

function AlertForm({ target }: { target: Pick<Incident, "id" | "status"> }) {
  const save = useContext(SaveContext);
  const [status, setStatus] = useState<AlertFilters["status"]>("");
  const [page, setPage] = useState(0);
  const alerts = useAlerts({ status, severity: "", source: "", serviceId: "", acknowledged: "", from: "", to: "" }, page);
  const { control, handleSubmit, reset, setError, formState: { errors } } = useForm<z.infer<typeof associationSchema>>({
    resolver: zodResolver(associationSchema), defaultValues: { alertId: "" },
  });
  function changePage(next: number) { reset(); setPage(next); }
  return <form className="space-y-4" noValidate onSubmit={handleSubmit(({ alertId }) => {
    if (!alerts.data?.items.some(alert => alert.id === alertId)) {
      setError("alertId", { message: "Select an alert from the current page." });
      return;
    }
    return save?.({ kind: "link", target, alertId });
  })}>
    <Field>
      <FieldLabel htmlFor="condition">Condition</FieldLabel>
      <FilterSelect
        id="condition"
        value={status}
        options={Object.entries(conditions).map(([key, text]) => ({ value: key, label: text }))}
        onChange={next => { setStatus(next as AlertFilters["status"]); changePage(0); }}
      />
    </Field>
    <SettingsList state={queryView(alerts, "alert")} label="alerts">{data => <>
      <Field>
        <FieldLabel htmlFor="alert-id">Workspace alert</FieldLabel>
        <Controller
          name="alertId"
          control={control}
          render={({ field }) => (
            <FormSelect
              id="alert-id"
              name={field.name}
              value={field.value}
              disabled={!data.items.length}
              invalid={!!errors.alertId}
              placeholder={data.items.length ? "Select an alert" : "No matching alerts"}
              options={data.items.map(alert => ({
                value: alert.id,
                label: `${alert.serviceName} · ${alert.title} · ${alert.firstSeenAt}`,
              }))}
              onChange={value => field.onChange(value)}
            />
          )}
        />
        <FieldError errors={[errors.alertId]} />
      </Field>
      <PageControls label="Alert pagination" page={page} hasNext={data.hasNext && page < 1000} onPageChange={changePage} />
      <Footer label="Associate alert" disabled={!data.items.length} />
    </>}</SettingsList>
  </form>;
}

export function AssociateAlert({ target }: { target?: Pick<Incident, "id" | "status"> }) {
  return <ActionDialog action="Associate alert" description="An alert can belong to only one incident.">
    {target && <AlertForm target={target} />}
  </ActionDialog>;
}
