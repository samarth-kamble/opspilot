"use client";

import { useRef, useState } from "react";
import { toApiError } from "@/lib/api/errors";
import { useServiceChoices } from "@/features/monitoring/hooks/use-monitoring";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { Plus } from "lucide-react";
import { SettingsDialogContent, SettingsDialogFooter, SettingsDialogHeader } from "@/components/layouts/settings/settings-dialog";
import { Button } from "@/components/ui/button";
import { Dialog, DialogClose, DialogDescription, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NativeSelect, NativeSelectOption } from "@/components/ui/native-select";
import { ServiceSelect, ServicePages, type ServicePaging, type ServiceOptions } from "@/features/monitoring/components/service-select";
import { integrationSchema, type IntegrationInput } from "./contracts";

type Create = (values: IntegrationInput) => Promise<void>;

export function IntegrationForm({ services, paging, create, busy }: {
  services?: ServiceOptions; paging?: ServicePaging; create?: Create; busy?: boolean;
}) {
  const { register, setValue, setError, handleSubmit, formState: { errors } } = useForm<IntegrationInput>({
    resolver: zodResolver(integrationSchema),
    mode: "onTouched",
    defaultValues: { name: "", serviceId: "", type: "GENERIC_WEBHOOK" },
  });
  return (
    <form className="space-y-5" noValidate onSubmit={handleSubmit(async (values) => {
      if (!create || busy) return;
      if (!services?.some(service => service.id === values.serviceId)) {
        setError("serviceId", { message: "Select an active service." });
        return;
      }
      try { await create(values); } catch (error) {
        setError("root", { message: toApiError(error).message });
      }
    })}>
      <Field data-invalid={!!errors.name}>
        <FieldLabel htmlFor="integration-name">Integration name</FieldLabel>
        <Input id="integration-name" required maxLength={150} {...register("name")} aria-invalid={!!errors.name}
          aria-describedby={errors.name ? "name-error" : undefined} />
        <FieldError id="name-error" errors={[errors.name]} />
      </Field>
      <Field data-invalid={!!errors.serviceId}>
        <FieldLabel htmlFor="integration-service">Service</FieldLabel>
        <ServiceSelect id="integration-service" required services={services} placeholder="Select a registered service"
          {...register("serviceId")} aria-invalid={!!errors.serviceId}
          aria-describedby={errors.serviceId ? "service-error" : undefined} />
        <ServicePages paging={paging && { ...paging, change: (page) => {
          setValue("serviceId", "");
          paging.change(page);
        } }} />
        <FieldError id="service-error" errors={[errors.serviceId]} />
      </Field>
      <Field>
        <FieldLabel htmlFor="integration-type">Integration type</FieldLabel>
        <NativeSelect className="w-full [&_select]:h-10" id="integration-type" {...register("type")}>
          <NativeSelectOption value="GENERIC_WEBHOOK">Generic webhook</NativeSelectOption>
        </NativeSelect>
      </Field>
      {errors.root && <p role="alert" className="text-sm text-critical">{errors.root.message}</p>}
      <SettingsDialogFooter>
        <DialogClose disabled={busy} render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
        <Button type="submit" disabled={!create || busy || !services?.length}>{busy ? "Creating…" : "Create integration"}</Button>
      </SettingsDialogFooter>
    </form>
  );
}

export function CreateIntegration({ create }: { create?: Create }) {
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const lock = useRef(false);
  async function submit(values: IntegrationInput) {
    if (!create || lock.current) return;
    lock.current = true;
    setBusy(true);
    try {
      await create(values);
      setOpen(false);
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }
  return (
    <Dialog open={open} onOpenChange={(next) => { if (!lock.current) setOpen(next); }}>
      <DialogTrigger render={<Button className="h-10 px-4" />}><Plus aria-hidden="true" /> New integration</DialogTrigger>
      <SettingsDialogContent>
        <SettingsDialogHeader>
          <DialogTitle>New integration</DialogTitle>
          <DialogDescription>Connect an external alert source to a registered service.</DialogDescription>
        </SettingsDialogHeader>
        {open && <Registration create={create && submit} busy={busy} />}
      </SettingsDialogContent>
    </Dialog>
  );
}

function Registration({ create, busy }: { create?: Create; busy: boolean }) {
  const [page, setPage] = useState(0);
  const choices = useServiceChoices(page, false);
  return <IntegrationForm services={choices.services} paging={{ ...choices, change: setPage }} create={create} busy={busy} />;
}
