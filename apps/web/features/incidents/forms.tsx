"use client";

import { type ReactNode, useId, useState, createContext, useContext } from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import type { z } from "zod";
import { SettingsConfirmation, SettingsList } from "@/components/layouts/settings/settings-controls";
import { SettingsDialogContent, SettingsDialogFooter, SettingsDialogHeader } from "@/components/layouts/settings/settings-dialog";
import { Button } from "@/components/ui/button";
import { Dialog, DialogClose, DialogDescription, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NativeSelect, NativeSelectOption } from "@/components/ui/native-select";
import { Textarea } from "@/components/ui/textarea";
import { PageControls } from "@/components/shared/page-controls";
import { useWorkspaceMembers } from "@/features/organizations/hooks/use-management";
import { useMonitoringScope, queryView } from "@/features/monitoring/hooks/use-monitoring";
import { useAlerts } from "@/features/alerts/hooks";
import { toApiError } from "@/lib/api/errors";
import { useActions } from "./hooks";
import { conditions, type AlertFilters, severities } from "@/features/alerts/contracts";
import { associationSchema, createSchema, editSchema, eligible, noteSchema, resolutionSchema,
  severity, transitions, metadataPatch, type Incident, type Operation } from "./contracts";

type Save = (operation: Operation) => Promise<void>;
const SaveContext = createContext<Save | null>(null);

function ActionDialog({ action, children, primary, description }: {
  action: string; children: ReactNode; primary?: boolean; description?: string;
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
    <DialogTrigger disabled={actions?.busy} render={<Button variant={primary ? "default" : "outline"} className="h-10" />}>{action}</DialogTrigger>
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
  const { register, handleSubmit, formState: { errors, dirtyFields, isDirty } } = useForm<z.infer<typeof editSchema>>({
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
      <NativeSelect id={id + "severity"} required className="w-full" {...register("severity")} aria-invalid={!!errors.severity}>
        <NativeSelectOption value="">Select severity</NativeSelectOption>
        {severity.options.map(key => <NativeSelectOption key={key} value={key}>{severities[key]}</NativeSelectOption>)}
      </NativeSelect>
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
        <NativeSelect id="assignee" name="assignedTo" className="w-full" disabled={!visible.length}
          value={assignedTo} onChange={event => setAssignedTo(event.target.value)}>
          <NativeSelectOption value="">{visible.length ? "Select a member" : "No eligible members"}</NativeSelectOption>
          {visible.map(member => <NativeSelectOption key={member.userId} value={member.userId}>
            {member.name} · {member.email}
          </NativeSelectOption>)}
        </NativeSelect>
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

export function InvestigationNote({ target }: { target?: Pick<Incident, "id" | "status"> }) {
  const actions = useActions();
  const { register, handleSubmit, setError, reset, formState: { errors, isSubmitting } } = useForm<z.infer<typeof noteSchema>>({
    resolver: zodResolver(noteSchema), mode: "onTouched",
  });
  return <form noValidate onSubmit={handleSubmit(async ({ message }) => {
    if (!target || !actions || actions.busy) return;
    try {
      await actions.submit({ kind: "note", target, message });
      reset({ message: "" });
    } catch (error) {
      setError("root", { message: toApiError(error).message });
    }
  })} className="max-w-3xl space-y-3">
    <Field>
      <FieldLabel htmlFor="message">Investigation note</FieldLabel>
      <Textarea id="message" required readOnly={isSubmitting} maxLength={2000} {...register("message")} aria-invalid={!!errors.message} />
      <FieldError errors={[errors.message, errors.root]} />
    </Field>
    <Button type="submit" disabled={!target || !actions || actions.busy || isSubmitting}>Add note</Button>
  </form>;
}

function AlertForm({ target }: { target: Pick<Incident, "id" | "status"> }) {
  const save = useContext(SaveContext);
  const [status, setStatus] = useState<AlertFilters["status"]>("");
  const [page, setPage] = useState(0);
  const alerts = useAlerts({ status, severity: "", source: "", serviceId: "", acknowledged: "", from: "", to: "" }, page);
  const { register, handleSubmit, reset, setError, formState: { errors } } = useForm<z.infer<typeof associationSchema>>({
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
      <NativeSelect id="condition" className="w-full" value={status}
        onChange={event => { setStatus(event.target.value as AlertFilters["status"]); changePage(0); }}>
        <NativeSelectOption value="">All</NativeSelectOption>
        {Object.entries(conditions).map(([key, text]) => <NativeSelectOption key={key} value={key}>{text}</NativeSelectOption>)}
      </NativeSelect>
    </Field>
    <SettingsList state={queryView(alerts, "alert")} label="alerts">{data => <>
      <Field>
        <FieldLabel htmlFor="alert-id">Workspace alert</FieldLabel>
        <NativeSelect id="alert-id" className="w-full min-w-0" {...register("alertId")} aria-invalid={!!errors.alertId}>
          <NativeSelectOption value="">{data.items.length ? "Select an alert" : "No matching alerts"}</NativeSelectOption>
          {data.items.map(alert => <NativeSelectOption key={alert.id} value={alert.id}>
            {alert.serviceName} · {alert.title} · {alert.firstSeenAt}
          </NativeSelectOption>)}
        </NativeSelect>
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
