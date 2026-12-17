"use client";

import { useId, useRef, type ReactNode } from "react";
import { useForm, type DefaultValues, type UseFormReturn } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NativeSelect, NativeSelectOption } from "@/components/ui/native-select";
import { Textarea } from "@/components/ui/textarea";
import { slugFromName } from "@/features/organizations/schemas/organization";
import { environmentLabels, serviceTypeLabels } from "../presentation";
import { healthConfigurationSchema, serviceDetailsSchema, type HealthConfigurationInput, type ServiceDetailsInput } from "../schemas/service";

type FieldAttributes = { id: string; "aria-invalid": boolean; "aria-describedby"?: string };

function LabeledField({ label, error, wide, children }: {
  label: string;
  error?: string;
  wide?: boolean;
  children: (attributes: FieldAttributes) => ReactNode;
}) {
  const id = useId();
  return (
    <Field data-invalid={!!error} className={wide ? "sm:col-span-2" : undefined}>
      <FieldLabel htmlFor={id}>{label}</FieldLabel>
      {children({ id, "aria-invalid": !!error, "aria-describedby": error ? id + "-error" : undefined })}
      {error && <FieldError id={id + "-error"}>{error}</FieldError>}
    </Field>
  );
}

const fieldGrid = "grid min-w-0 gap-x-5 gap-y-4 sm:grid-cols-2 [&_[data-slot=input]]:h-11 [&_select]:h-11";

export function useServiceForm(values: DefaultValues<ServiceDetailsInput>) {
  return useForm<ServiceDetailsInput>({ resolver: zodResolver(serviceDetailsSchema), defaultValues: values, mode: "onTouched" });
}

export function useHealthForm(values: DefaultValues<HealthConfigurationInput>) {
  return useForm<HealthConfigurationInput>({ resolver: zodResolver(healthConfigurationSchema), defaultValues: values, mode: "onTouched" });
}

export function ServiceFields({ form, disabled = false, generateSlug = false, label }: {
  form: UseFormReturn<ServiceDetailsInput>;
  disabled?: boolean;
  generateSlug?: boolean;
  label: string;
}) {
  const editedSlug = useRef(false);
  const { register, setValue, formState: { errors, defaultValues } } = form;

  return (
    <fieldset disabled={disabled} aria-label={label} className={fieldGrid}>
      <LabeledField label="Name" error={errors.name?.message}>
        {(attrs) => <Input {...attrs} required maxLength={150}
          {...register("name", { onChange: (event) => {
            if (generateSlug && !editedSlug.current) setValue("slug", slugFromName(event.target.value));
          } })} />}
      </LabeledField>
      <LabeledField label="Slug" error={errors.slug?.message}>
        {(attrs) => <Input {...attrs} required maxLength={100} autoCapitalize="none" spellCheck={false}
          {...register("slug", { onChange: () => { editedSlug.current = true; } })} />}
      </LabeledField>
      <LabeledField label="Environment" error={errors.environment?.message}>
        {(attrs) => <NativeSelect {...attrs} className="w-full" required defaultValue={defaultValues?.environment ?? ""} {...register("environment")}>
          <NativeSelectOption value="" disabled>Choose environment</NativeSelectOption>
          {Object.entries(environmentLabels).map(([value, text]) => (
            <NativeSelectOption key={value} value={value}>{text}</NativeSelectOption>
          ))}
        </NativeSelect>}
      </LabeledField>
      <LabeledField label="Service type" error={errors.serviceType?.message}>
        {(attrs) => <NativeSelect {...attrs} className="w-full" required defaultValue={defaultValues?.serviceType ?? ""} {...register("serviceType")}>
          <NativeSelectOption value="" disabled>Choose service type</NativeSelectOption>
          {Object.entries(serviceTypeLabels).map(([value, text]) => (
            <NativeSelectOption key={value} value={value}>{text}</NativeSelectOption>
          ))}
        </NativeSelect>}
      </LabeledField>
      <LabeledField label="Base URL (optional)" wide error={errors.baseUrl?.message}>
        {(attrs) => <Input {...attrs} type="url" maxLength={2048} {...register("baseUrl")} />}
      </LabeledField>
      <LabeledField label="Description (optional)" wide error={errors.description?.message}>
        {(attrs) => <Textarea {...attrs} rows={3} maxLength={4000} {...register("description")} />}
      </LabeledField>
    </fieldset>
  );
}

const numericFields = [
  { key: "expectedStatusMin", label: "Expected status minimum", min: 100, max: 599, deps: "expectedStatusMax" },
  { key: "expectedStatusMax", label: "Expected status maximum", min: 100, max: 599 },
  { key: "intervalSeconds", label: "Interval (seconds)", min: 10, max: 3600, deps: "timeoutMs" },
  { key: "timeoutMs", label: "Timeout (ms)", min: 100, max: 30000 },
  { key: "failureThreshold", label: "Failure threshold", min: 1, max: 10 },
  { key: "recoveryThreshold", label: "Recovery threshold", min: 1, max: 10 },
] as const;

export function HealthConfigurationFields({ form, disabled = false, label }: {
  form: UseFormReturn<HealthConfigurationInput>;
  disabled?: boolean;
  label: string;
}) {
  const { register, formState: { errors, defaultValues } } = form;
  return (
    <fieldset disabled={disabled} aria-label={label} className={fieldGrid}>
      <LabeledField label="Endpoint URL" wide error={errors.endpointUrl?.message}>
        {(attrs) => <Input {...attrs} type="url" required maxLength={2048} {...register("endpointUrl")} />}
      </LabeledField>
      <LabeledField label="HTTP method" wide error={errors.method?.message}>
        {(attrs) => <NativeSelect {...attrs} required className="w-full" defaultValue={defaultValues?.method ?? ""} {...register("method")}>
          <NativeSelectOption value="" disabled>Choose method</NativeSelectOption>
          <NativeSelectOption value="GET">GET</NativeSelectOption>
          <NativeSelectOption value="HEAD">HEAD</NativeSelectOption>
        </NativeSelect>}
      </LabeledField>
      {numericFields.map(({ key, label, min, max, ...options }) => (
        <LabeledField key={key} label={label} error={errors[key]?.message}>
          {(attrs) => <Input {...attrs} type="number" inputMode="numeric" min={min} max={max} step={1} required
            {...register(key, { valueAsNumber: true, ...options })} />}
        </LabeledField>
      ))}
    </fieldset>
  );
}
