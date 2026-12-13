"use client";

import { useRef, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Dialog, DialogClose, DialogDescription, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { SettingsDialogContent, SettingsDialogFooter, SettingsDialogHeader } from "@/components/layouts/settings/settings-dialog";
import { SettingsSection } from "@/components/layouts/settings/settings-section";
import { SettingsConfirmation, SettingsList } from "@/components/layouts/settings/settings-controls";
import { SessionScopeError, toApiError } from "@/lib/api/errors";
import { useAuthStore } from "@/stores/auth-store";
import { useWorkspace } from "../../workspace-context";
import { workspacePath } from "../../workspace-route";
import { createOrganizationSchema } from "../../schemas/organization";
import { useWorkspaceDetails, useWorkspaceManagement, useWorkspaceMembers } from "../../hooks/use-management";
import type { Organization } from "../../types/contracts";
import { managedRoles } from "./permissions";

const settingsSchema = createOrganizationSchema.extend({
  logo: z.string().trim().max(2048, "Use a shorter logo address.")
    .refine((value) => !value || (/^https?:\/\/\S+$/i.test(value) && URL.canParse(value)), "Enter a valid HTTP or HTTPS address."),
});

function WorkspaceDetailsForm({ organization }: { organization: Organization }) {
  const router = useRouter();
  const changes = useWorkspaceManagement();
  const locked = useRef(false);
  const editable = managedRoles(organization.role).length > 0;
  const { register, handleSubmit, setError, reset, formState: { errors, isDirty, isSubmitting } } = useForm({
    resolver: zodResolver(settingsSchema),
    defaultValues: { name: organization.name, slug: organization.slug, logo: organization.logo ?? "" },
  });

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (locked.current || !editable) return;
    locked.current = true;
    try {
      await handleSubmit(async (values) => {
        try {
          const updated = await changes.mutateAsync({ type: "update", values });
          if (!updated || useAuthStore.getState().organization?.id !== updated.id) return;
          if (updated.slug !== organization.slug) router.replace(`${workspacePath(updated.slug)}/settings`);
          else reset({ name: updated.name, slug: updated.slug, logo: updated.logo ?? "" });
        } catch (error) {
          const problem = toApiError(error);
          if (problem.status === 409 && !(problem instanceof SessionScopeError)) {
            setError("slug", { message: "This workspace slug is already in use." });
          } else setError("root", { message: problem.message });
        }
      })(event);
    } finally { locked.current = false; }
  }
  return (
    <form className="w-full" noValidate onSubmit={submit}>
      <div className="grid gap-x-5 gap-y-4 sm:grid-cols-2">
      {(["name", "slug", "logo"] as const).map((field) => {
        const id = `settings-workspace-${field}`;
        const error = errors[field];
        return (
          <Field key={field} data-invalid={!!error} className={field === "logo" ? "gap-2 sm:col-span-2" : "gap-2"}>
            <FieldLabel htmlFor={id}>{field === "name" ? "Workspace name" : field === "slug" ? "Workspace slug" : "Logo URL (optional)"}</FieldLabel>
            <div className="min-w-0 space-y-2">
              <Input {...register(field)} id={id} type={field === "logo" ? "url" : "text"}
                className="h-11 rounded-md border-muted-foreground/60"
                readOnly={!editable} disabled={isSubmitting} aria-invalid={!!error} aria-describedby={error ? id + "-error" : undefined} />
              {error && <FieldError id={id + "-error"}>{error.message}</FieldError>}
            </div>
          </Field>
        );
      })}
      </div>
      {errors.root && <FieldError role="alert" className="mt-3">{errors.root.message}</FieldError>}
      {editable && <div className="mt-4 flex justify-end">
        <Button type="submit" className="h-10 px-4" disabled={!isDirty || isSubmitting}>{isSubmitting ? "Saving…" : "Save changes"}</Button>
      </div>}
    </form>
  );
}

function OwnershipTransfer() {
  const { id, role } = useWorkspace();
  const userId = useAuthStore((state) => state.user?.id);
  const [open, setOpen] = useState(false);
  const members = useWorkspaceMembers(open);
  const change = useWorkspaceManagement();
  const [selected, setSelected] = useState("");
  const [error, setError] = useState("");
  const lock = useRef(false);
  const candidates = members.data?.filter((member) => member.active && member.userId !== userId) ?? [];
  const target = candidates.find((member) => member.id === selected);

  async function transfer() {
    if (lock.current || !target || role !== "OWNER" || useAuthStore.getState().organization?.id !== id) return;
    lock.current = true;
    setError("");
    try { await change.mutateAsync({ type: "transfer", member: target }); setOpen(false); }
    catch (failure) { setError(toApiError(failure).message); }
    finally { lock.current = false; }
  }
  return (
    <Dialog open={open} onOpenChange={(next) => {
      if (lock.current) return;
      setOpen(next);
      if (next) { setSelected(""); setError(""); }
    }}>
      <DialogTrigger render={<Button variant="outline" className="h-10 px-4" />}>Transfer ownership</DialogTrigger>
      <SettingsDialogContent>
        <SettingsDialogHeader>
          <DialogTitle>Transfer ownership</DialogTitle>
          <DialogDescription>Choose another active member to become the owner. You’ll become an admin.</DialogDescription>
        </SettingsDialogHeader>
        <Field>
          <FieldLabel id="ownership-member-label">New owner</FieldLabel>
          <Select value={selected} onValueChange={(value) => setSelected(value ?? "")} disabled={!candidates.length || change.isPending}
            items={candidates.map(({ id, name }) => ({ value: id, label: name }))}>
            <SelectTrigger aria-labelledby="ownership-member-label" className="w-full">
              <SelectValue placeholder={members.isPending ? "Loading members…" : candidates.length ? "Select a member" : "No eligible members"} />
            </SelectTrigger>
            <SelectContent>{candidates.map(({ id, name, email }) => <SelectItem key={id} value={id}>{name} ({email})</SelectItem>)}</SelectContent>
          </Select>
          {members.isError && <FieldError role="alert">Couldn’t load members.</FieldError>}
        </Field>
        {error && <FieldError role="alert">{error}</FieldError>}
        <SettingsDialogFooter>
          <DialogClose disabled={change.isPending} render={<Button variant="outline" />}>Cancel</DialogClose>
          <Button disabled={!target || change.isPending} onClick={() => void transfer()}>Transfer ownership</Button>
        </SettingsDialogFooter>
      </SettingsDialogContent>
    </Dialog>
  );
}

export function WorkspaceGeneral() {
  const context = useWorkspace();
  const details = useWorkspaceDetails();
  const changes = useWorkspaceManagement();
  const router = useRouter();
  async function deactivate() {
    await changes.mutateAsync({ type: "deactivate" });
    router.replace("/organizations");
  }
  const canManage = context.role === "OWNER" && details.data?.role === "OWNER";
  return (
    <div className="min-w-0 divide-y divide-border">
      <SettingsSection id="workspace-general-heading" title="Workspace details">
        <SettingsList label="workspace details" state={details.isError ? { status: "error" } : details.data
          ? { status: "ready", data: details.data } : { status: "loading" }}>
          {(organization) => (
            <div className={organization.logo ? "grid gap-4 sm:grid-cols-[minmax(0,1fr)_auto]" : undefined}>
              <WorkspaceDetailsForm key={organization.id} organization={organization} />
              {organization.logo && <Avatar size="lg" aria-label="Workspace logo">
                <AvatarImage src={organization.logo} alt="" referrerPolicy="no-referrer" />
                <AvatarFallback aria-hidden="true">{Array.from(organization.name)[0]?.toUpperCase()}</AvatarFallback>
              </Avatar>}
            </div>
          )}
        </SettingsList>
      </SettingsSection>
      {canManage && (
        <>
          <SettingsSection id="ownership-heading" title="Ownership">
            <OwnershipTransfer />
          </SettingsSection>
          <SettingsSection id="deactivation-heading" title="Deactivation">
            <SettingsConfirmation action="Deactivate workspace" description="Members will lose access to this workspace." onConfirm={deactivate} destructive />
          </SettingsSection>
        </>
      )}
    </div>
  );
}
