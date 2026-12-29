"use client";

import { useId, useRef, type ReactNode } from "react";
import { Controller, useForm, type DefaultValues, type UseFormReturn } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { FormSelect } from "@/components/shared/filter-select";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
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

const fieldGrid = "grid min-w-0 gap-x-5 gap-y-4 sm:grid-cols-2 [&_[data-slot=input]]:h-11 [&_[data-slot=select-trigger]]:h-11";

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
  const { register, control, setValue, formState: { errors } } = form;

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
        {(attrs) => (
          <Controller
            name="environment"
            control={control}
            render={({ field }) => (
              <FormSelect
                id={attrs.id}
                name={field.name}
                value={field.value}
                disabled={disabled}
                invalid={attrs["aria-invalid"]}
                describedBy={attrs["aria-describedby"]}
                placeholder="Choose environment"
                options={Object.entries(environmentLabels).map(([value, label]) => ({ value, label }))}
                onChange={value => field.onChange(value)}
              />
            )}
          />
        )}
      </LabeledField>
      <LabeledField label="Service type" error={errors.serviceType?.message}>
        {(attrs) => (
          <Controller
            name="serviceType"
            control={control}
            render={({ field }) => (
              <FormSelect
                id={attrs.id}
                name={field.name}
                value={field.value}
                disabled={disabled}
                invalid={attrs["aria-invalid"]}
                describedBy={attrs["aria-describedby"]}
                placeholder="Choose service type"
                options={Object.entries(serviceTypeLabels).map(([value, label]) => ({ value, label }))}
                onChange={value => field.onChange(value)}
              />
            )}
          />
        )}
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
  const { register, control, formState: { errors } } = form;
  return (
    <fieldset disabled={disabled} aria-label={label} className={fieldGrid}>
      <LabeledField label="Endpoint URL" wide error={errors.endpointUrl?.message}>
        {(attrs) => <Input {...attrs} type="url" required maxLength={2048} {...register("endpointUrl")} />}
      </LabeledField>
      <LabeledField label="HTTP method" wide error={errors.method?.message}>
        {(attrs) => (
          <Controller
            name="method"
            control={control}
            render={({ field }) => (
              <FormSelect
                id={attrs.id}
                name={field.name}
                value={field.value}
                disabled={disabled}
                invalid={attrs["aria-invalid"]}
                describedBy={attrs["aria-describedby"]}
                placeholder="Choose method"
                options={[
                  { value: "GET", label: "GET" },
                  { value: "HEAD", label: "HEAD" },
                ]}
                onChange={value => field.onChange(value)}
              />
            )}
          />
        )}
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
