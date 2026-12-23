"use client";

import { type ReactNode, useId } from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import type { z } from "zod";
import { SettingsConfirmation } from "@/components/layouts/settings/settings-controls";
import { SettingsDialogContent, SettingsDialogFooter, SettingsDialogHeader } from "@/components/layouts/settings/settings-dialog";
import { Button } from "@/components/ui/button";
import { Dialog, DialogClose, DialogDescription, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NativeSelect, NativeSelectOption } from "@/components/ui/native-select";
import { Textarea } from "@/components/ui/textarea";
import { severities } from "@/features/alerts/contracts";
import type { Member } from "@/features/organizations/types/contracts";
import { associationSchema, createSchema, editSchema, eligible, noteSchema, resolutionSchema,
  severity, transitions, type Incident } from "./contracts";

function ActionDialog({ action, children, primary, description }: {
  action: string; children: ReactNode; primary?: boolean; description?: string;
}) {
  return <Dialog>
    <DialogTrigger render={<Button variant={primary ? "default" : "outline"} className="h-10" />}>{action}</DialogTrigger>
    <SettingsDialogContent>
      <SettingsDialogHeader>
        <DialogTitle>{action}</DialogTitle>
        <DialogDescription>{description ?? "Saving isn’t available yet."}</DialogDescription>
      </SettingsDialogHeader>
      {children}
      <SettingsDialogFooter>
        <DialogClose render={<Button variant="outline" />}>Cancel</DialogClose>
        <Button disabled>{action}</Button>
      </SettingsDialogFooter>
    </SettingsDialogContent>
  </Dialog>;
}

export function MetadataDialog({ incident }: { incident?: Incident }) {
  return <ActionDialog action={incident ? "Edit incident" : "Create incident"} primary={!incident}>
    <MetadataForm incident={incident} />
  </ActionDialog>;
}

export function MetadataForm({ incident }: { incident?: Incident }) {
  const id = useId();
  const { register, formState: { errors } } = useForm<z.infer<typeof editSchema>>({
    resolver: zodResolver(incident ? editSchema : createSchema), mode: "onTouched",
    defaultValues: { title: incident?.title, severity: incident?.severity,
      description: incident?.description ?? "", rootCause: incident?.rootCause ?? "" },
  });
  return <form noValidate className="space-y-4" onSubmit={event => event.preventDefault()}>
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
  </form>;
}

function ResolutionForm({ incident }: { incident: Incident }) {
  const { register, formState: { errors } } = useForm<z.infer<typeof resolutionSchema>>({
    resolver: zodResolver(resolutionSchema), mode: "onTouched", defaultValues: { rootCause: incident.rootCause ?? "" },
  });
  return <form className="space-y-4" onSubmit={event => event.preventDefault()}>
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
  </form>;
}

export function Lifecycle({ incident }: { incident: Incident }) {
  return transitions[incident.status].map(next => next === "RESOLVED"
    ? <ActionDialog key={next} action="Resolve incident" description="Resolution is final. Only investigation notes can be added afterwards. Saving isn’t available yet.">
        <ResolutionForm incident={incident} />
      </ActionDialog>
    : <SettingsConfirmation key={next} action={next === "INVESTIGATING" ? "Start investigation" : "Mark mitigated"}
        description={next === "INVESTIGATING" ? "This incident cannot return to Open." : "After mitigation, the only remaining transition is resolution."} />);
}

export function Assignment({ incident, members }: { incident: Incident; members?: readonly Member[] }) {
  const options = members?.filter(eligible);
  return <>
    <ActionDialog action={incident.assignedTo ? "Reassign" : "Assign engineer"}>
      <Field>
        <FieldLabel htmlFor="assignee">Engineer</FieldLabel>
        <NativeSelect id="assignee" name="assignedTo" className="w-full" disabled={!options?.length}>
          <NativeSelectOption value="">{!members ? "Members unavailable" : options?.length ? "Select a member" : "No eligible members"}</NativeSelectOption>
          {options?.map(member => <NativeSelectOption key={member.userId} value={member.userId}>
            {member.name} · {member.email}
          </NativeSelectOption>)}
        </NativeSelect>
      </Field>
    </ActionDialog>
    {incident.assignedTo && <SettingsConfirmation action="Unassign" description="Remove the current assignment without changing incident status?" />}
  </>;
}

export function InvestigationNote() {
  const { register, formState: { errors } } = useForm<z.infer<typeof noteSchema>>({
    resolver: zodResolver(noteSchema), mode: "onTouched",
  });
  return <form onSubmit={event => event.preventDefault()} className="max-w-3xl space-y-3">
    <Field>
      <FieldLabel htmlFor="message">Investigation note</FieldLabel>
      <Textarea id="message" required maxLength={2000} {...register("message")} aria-invalid={!!errors.message} />
      <FieldError errors={[errors.message]} />
    </Field>
    <Button disabled>Add note</Button>
  </form>;
}

function AlertForm() {
  const { register, formState: { errors } } = useForm<z.infer<typeof associationSchema>>({
    resolver: zodResolver(associationSchema), mode: "onTouched",
  });
  return <form onSubmit={event => event.preventDefault()}>
    <Field>
      <FieldLabel htmlFor="alert-id">Workspace alert ID</FieldLabel>
      <Input id="alert-id" required {...register("alertId")} aria-invalid={!!errors.alertId} />
      <FieldError errors={[errors.alertId]} />
    </Field>
  </form>;
}

export function AssociateAlert() {
  return <ActionDialog action="Associate alert" description="An alert can belong to only one incident. Linking isn’t available yet.">
    <AlertForm />
  </ActionDialog>;
}
