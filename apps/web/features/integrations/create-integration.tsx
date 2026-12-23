"use client";

import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { Plus } from "lucide-react";
import { SettingsDialogContent, SettingsDialogFooter, SettingsDialogHeader } from "@/components/layouts/settings/settings-dialog";
import { Button } from "@/components/ui/button";
import { Dialog, DialogClose, DialogDescription, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NativeSelect, NativeSelectOption } from "@/components/ui/native-select";
import { ServiceSelect, type ServiceOptions } from "@/features/monitoring/components/service-select";
import { integrationSchema, type IntegrationInput } from "./contracts";

export function IntegrationForm({ services }: { services?: ServiceOptions }) {
  const { register, formState: { errors } } = useForm<IntegrationInput>({
    resolver: zodResolver(integrationSchema),
    mode: "onTouched",
    defaultValues: { name: "", serviceId: "", type: "GENERIC_WEBHOOK" },
  });
  return (
    <form className="space-y-5" onSubmit={(event) => event.preventDefault()}>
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
        <FieldError id="service-error" errors={[errors.serviceId]} />
      </Field>
      <Field>
        <FieldLabel htmlFor="integration-type">Integration type</FieldLabel>
        <NativeSelect className="w-full [&_select]:h-10" id="integration-type" {...register("type")}>
          <NativeSelectOption value="GENERIC_WEBHOOK">Generic webhook</NativeSelectOption>
        </NativeSelect>
      </Field>
      <p className="text-sm text-muted-foreground">Integration creation isn’t available yet.</p>
      <SettingsDialogFooter>
        <DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
        <Button type="submit" disabled>Create integration</Button>
      </SettingsDialogFooter>
    </form>
  );
}

export function CreateIntegration({ services }: { services?: ServiceOptions }) {
  return (
    <Dialog>
      <DialogTrigger render={<Button className="h-10 px-4" />}><Plus aria-hidden="true" /> New integration</DialogTrigger>
      <SettingsDialogContent>
        <SettingsDialogHeader>
          <DialogTitle>New integration</DialogTitle>
          <DialogDescription>Connect an external alert source to a registered service.</DialogDescription>
        </SettingsDialogHeader>
        <IntegrationForm services={services} />
      </SettingsDialogContent>
    </Dialog>
  );
}
