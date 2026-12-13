"use client";

import Link from "next/link";
import { ArrowLeft, ArrowRight, Building2, Link2 } from "lucide-react";
import { useRef, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { toast } from "sonner";
import { useForm, useWatch } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import type { z } from "zod";
import { OnboardingPanel } from "@/components/layouts/onboarding-panel";
import { Button } from "@/components/ui/button";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { SessionScopeError, toApiError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import { useActivateOrganization, useCreateOrganization } from "../hooks/use-organizations";
import type { Organization } from "../types/contracts";
import { workspacePath } from "../workspace-route";
import {
  createOrganizationSchema,
  slugFromName,
} from "../schemas/organization";

type Values = z.input<typeof createOrganizationSchema>;
const workspaceInput =
  "h-11 rounded-md border-muted-foreground/85 bg-background! aria-invalid:ring-0 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-card aria-invalid:focus-visible:ring-2 aria-invalid:focus-visible:ring-destructive";

export function CreateOrganizationForm() {
  const router = useRouter();
  const create = useCreateOrganization();
  const activate = useActivateOrganization();
  const inFlight = useRef(false);
  const created = useRef<Organization | null>(null);
  const [saved, setSaved] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const editedSlug = useRef(false);
  const {
    control,
    register,
    setValue,
    setError,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<Values>({
    resolver: zodResolver(createOrganizationSchema),
    defaultValues: { name: "", slug: "" },
    mode: "onTouched",
  });
  const name = register("name");
  const slug = register("slug");
  const [draftName, draftSlug] = useWatch({ control, name: ["name", "slug"] });
  const previewName = draftName.trim();
  const previewSlug = draftSlug.trim().toLowerCase();

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (inFlight.current) return;
    inFlight.current = true;
    setFailure(null);
    const userId = useAuthStore.getState().user?.id;
    try {
      await handleSubmit(async (values) => {
        try {
          if (!created.current) {
            const organization = await create.mutateAsync(values);
            created.current = organization;
            setSaved(true);
            toast.success("Workspace created.", { id: `workspace-created-${organization.id}` });
          }
          if (useAuthStore.getState().user?.id !== userId) return;
          const { id, slug } = created.current;
          await activate.mutateAsync(id);
          const state = useAuthStore.getState();
          if (state.user?.id === userId && state.organization?.id === id) router.replace(workspacePath(slug));
        } catch (error) {
          const problem = toApiError(error);
          if (!created.current && problem.status === 409 && !(problem instanceof SessionScopeError)) {
            setError("slug", { message: "This workspace slug is already in use." }, { shouldFocus: true });
          } else {
            setFailure(created.current ? "Workspace created. Couldn’t open it. Try again." : problem.message);
          }
        }
      })(event);
    } finally {
      inFlight.current = false;
    }
  }

  return (
    <OnboardingPanel className="max-w-4xl" aria-labelledby="create-workspace">
      <Button
        variant="ghost"
        nativeButton={false}
        className="-ml-2 mb-6 text-muted-foreground hover:text-foreground md:mb-8"
        render={<Link href="/organizations" />}
      >
        <ArrowLeft aria-hidden="true" />
        View existing workspaces
      </Button>
      <div className="grid gap-6 md:grid-cols-2 md:items-start md:gap-8">
        <div className="min-w-0 space-y-6">
          <h1
            id="create-workspace"
            className="max-w-sm text-3xl leading-tight font-semibold tracking-tight text-balance sm:text-4xl md:text-5xl"
          >
            Create Your Workspace
          </h1>
          <div className="space-y-2">
            <h2 className="text-xs font-medium text-muted-foreground">
              Workspace preview
            </h2>
            <div className="flex min-h-16 items-center gap-3 rounded-xl border border-border px-3 py-2">
              <span
                aria-hidden="true"
                className="flex size-9 shrink-0 items-center justify-center rounded-md bg-primary text-sm font-semibold text-primary-foreground"
              >
                {previewName ? (
                  Array.from(previewName)[0]?.toUpperCase()
                ) : (
                  <Building2 className="size-4" />
                )}
              </span>
              <div className="min-w-0">
                <p className="truncate text-sm font-medium">
                  {previewName || "Unnamed workspace"}
                </p>
                {previewSlug && (
                  <p className="truncate font-mono text-xs text-muted-foreground">
                    {previewSlug}
                  </p>
                )}
              </div>
            </div>
          </div>
        </div>
        <form
          className="min-w-0 space-y-5 border-t border-border pt-6 md:border-t-0 md:border-l md:pt-0 md:pl-8"
          noValidate
          onSubmit={submit}
          aria-busy={isSubmitting}
        >
          <Field data-invalid={!!errors.name}>
            <FieldLabel htmlFor="workspace-name">Workspace Name</FieldLabel>
            <Input
              {...name}
              id="workspace-name"
              autoComplete="organization"
              required
              readOnly={saved}
              className={workspaceInput}
              aria-invalid={!!errors.name}
              placeholder="My Workspace"
              aria-describedby={
                errors.name ? "workspace-name-error" : undefined
              }
              onChange={(event) => {
                const value = event.currentTarget.value;
                void name.onChange(event);
                if (!editedSlug.current) {
                  setValue("slug", slugFromName(value), {
                    shouldValidate: !!errors.slug,
                  });
                }
              }}
            />
            {errors.name && (
              <FieldError id="workspace-name-error">
                {errors.name.message}
              </FieldError>
            )}
          </Field>
          <Field data-invalid={!!errors.slug}>
            <FieldLabel htmlFor="workspace-slug">Workspace Slug</FieldLabel>
            <div className="relative">
              <Link2
                aria-hidden="true"
                className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
              />
              <Input
                {...slug}
                id="workspace-slug"
                autoComplete="off"
                placeholder="my-workspace"
                autoCapitalize="none"
                spellCheck={false}
                required
                readOnly={saved}
                className={`${workspaceInput} pl-9 font-mono`}
                aria-invalid={!!errors.slug}
                aria-describedby={
                  errors.slug ? "workspace-slug-error" : "workspace-slug-help"
                }
                onChange={(event) => {
                  editedSlug.current = true;
                  void slug.onChange(event);
                }}
              />
            </div>
            {errors.slug ? (
              <FieldError id="workspace-slug-error">
                {errors.slug.message}
              </FieldError>
            ) : (
              <p
                id="workspace-slug-help"
                className="text-xs text-muted-foreground"
              >
                Generated from the name. You can edit it.
              </p>
            )}
          </Field>
          <div className="space-y-2 border-t border-border pt-4">
            <Button
              type="submit"
              className="h-10 w-full"
              disabled={isSubmitting}
            >
              {isSubmitting ? (saved ? "Opening workspace…" : "Creating workspace…") : saved ? "Open workspace" : "Create workspace"}
              <ArrowRight aria-hidden="true" />
            </Button>
            {failure && <p role="alert" className="text-sm text-critical">{failure}</p>}
          </div>
        </form>
      </div>
    </OnboardingPanel>
  );
}
