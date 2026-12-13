"use client";

import { useId, useRef, useState, type ReactNode, type FormEvent } from "react";
import { zodResolver } from "@hookform/resolvers/zod";
import { useForm, Controller } from "react-hook-form";
import { z } from "zod";
import { Button } from "@/components/ui/button";
import { Dialog, DialogClose, DialogDescription, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { SettingsDialogContent, SettingsDialogFooter, SettingsDialogHeader } from "@/components/layouts/settings/settings-dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Pagination, PaginationContent, PaginationItem } from "@/components/ui/pagination";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { SettingsConfirmation, SettingsList, SettingsTable } from "@/components/layouts/settings/settings-controls";
import { toApiError } from "@/lib/api/errors";
import { useWorkspace } from "../../workspace-context";
import { invitationRoleSchema, type Invitation, type Member } from "../../types/contracts";
import { useWorkspaceInvitations, useWorkspaceManagement, useWorkspaceMembers } from "../../hooks/use-management";
import { canManageMember, managedRoles, roleLabels, type EditableRole } from "./permissions";

const statuses: Record<Invitation["status"], string> = {
  PENDING: "Pending", ACCEPTED: "Accepted", REJECTED: "Declined", REVOKED: "Revoked", EXPIRED: "Expired",
};

function RoleSelect({ roles, value, onChange, invalid, errorId }: {
  roles: EditableRole[]; value?: EditableRole; onChange: (role: EditableRole) => void; invalid?: boolean; errorId?: string;
}) {
  const id = useId();
  return (
    <Field data-invalid={invalid}>
      <FieldLabel id={id}>Role</FieldLabel>
      <Select value={value ?? null} onValueChange={(next) => { if (next && roles.includes(next)) onChange(next); }}
        items={roles.map((role) => ({ value: role, label: roleLabels[role] }))}>
        <SelectTrigger aria-labelledby={id} aria-invalid={invalid} aria-describedby={errorId} className="w-full">
          <SelectValue placeholder="Select a role" />
        </SelectTrigger>
        <SelectContent side="top" sideOffset={8} align="start" alignItemWithTrigger={false}
          className="rounded-md border border-border p-1 shadow-lg ring-0">
          {roles.map((role) => (
            <SelectItem key={role} value={role}
              className="min-h-9 pl-3 data-highlighted:bg-accent data-highlighted:text-accent-foreground">
              {roleLabels[role]}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    </Field>
  );
}

const invitationForm = z.object({
  email: z.string().trim().max(255, "Use a shorter email address.").pipe(z.email("Enter a valid email address.")),
  role: invitationRoleSchema,
});

function MemberDialog({ roles, member, save, disabled }: {
  roles: EditableRole[];
  member?: Member;
  save: (values: { email: string; role: EditableRole }) => Promise<unknown>;
  disabled: boolean;
}) {
  const emailId = useId(), errorId = useId();
  const [open, setOpen] = useState(false);
  const lock = useRef(false);
  const invite = !member;
  const role = member?.role === "OWNER" ? undefined : member?.role;
  const defaults = { email: member?.email ?? "", role };
  const { register, control, reset, handleSubmit, setError, formState: { errors, isSubmitting } } = useForm<z.infer<typeof invitationForm>>({
    resolver: zodResolver(invitationForm), defaultValues: defaults,
  });
  const title = invite ? "Invite member" : "Change role";

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (lock.current || disabled) return;
    lock.current = true;
    try {
      await handleSubmit(async (values) => {
        if (!roles.includes(values.role)) {
          setError("role", { message: "Choose an available role." });
          return;
        }
        try { await save(values); setOpen(false); }
        catch (failure) { setError("root", { message: toApiError(failure).message }); }
      })(event);
    } finally { lock.current = false; }
  }

  return (
    <Dialog open={open} onOpenChange={(next) => {
      if (lock.current) return;
      setOpen(next);
      if (next) reset(defaults);
    }}>
      <DialogTrigger disabled={disabled} render={<Button variant={invite ? "default" : "outline"} className="h-10 px-4" />}>{title}</DialogTrigger>
      <SettingsDialogContent>
        <SettingsDialogHeader><DialogTitle>{title}</DialogTitle>
          <DialogDescription>{invite ? "Send an invitation to join this workspace." : member.name}</DialogDescription>
        </SettingsDialogHeader>
        <form noValidate onSubmit={submit} className="space-y-5">
          {invite && <Field data-invalid={!!errors.email}>
            <FieldLabel htmlFor={emailId}>Email address</FieldLabel>
            <Input {...register("email")} id={emailId} type="email" autoComplete="email" aria-invalid={!!errors.email}
              aria-describedby={errors.email ? emailId + "-error" : undefined} />
            {errors.email && <FieldError id={emailId + "-error"}>{errors.email.message}</FieldError>}
          </Field>}
          <Controller name="role" control={control} render={({ field, fieldState }) => (
            <>
              <RoleSelect roles={roles} value={field.value} onChange={field.onChange} invalid={!!fieldState.error} errorId={fieldState.error ? errorId : undefined} />
              {fieldState.error && <FieldError id={errorId}>{fieldState.error.message}</FieldError>}
            </>
          )} />
          {errors.root && <FieldError role="alert">{errors.root.message}</FieldError>}
          <SettingsDialogFooter>
            <DialogClose disabled={isSubmitting} render={<Button variant="outline" />}>Cancel</DialogClose>
            <Button type="submit" disabled={isSubmitting || disabled}>{isSubmitting ? "Please wait…" : invite ? "Send invitation" : "Save role"}</Button>
          </SettingsDialogFooter>
        </form>
      </SettingsDialogContent>
    </Dialog>
  );
}

function TableMessage({ columns, children }: { columns: number; children: ReactNode }) {
  return <TableRow><TableCell colSpan={columns} className="whitespace-normal py-5">{children}</TableCell></TableRow>;
}

export function WorkspaceMembers() {
  const { role } = useWorkspace();
  const roles = managedRoles(role);
  const query = useWorkspaceMembers();
  const change = useWorkspaceManagement();
  const columns = roles.length ? 4 : 3;
  const ownerCount = query.data?.filter(({ role }) => role === "OWNER").length ?? 0;
  return (
    <section className="space-y-4" aria-labelledby="workspace-members-heading">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="workspace-members-heading" className="text-lg font-semibold">Members</h2>
        {!!roles.length && <MemberDialog roles={roles} disabled={change.isPending} save={(values) => change.mutateAsync({ type: "invite", ...values })} />}
      </div>
      <SettingsTable>
        <TableHeader><TableRow><TableHead scope="col">Name</TableHead><TableHead scope="col">Email</TableHead><TableHead scope="col">Role</TableHead>{!!roles.length && <TableHead scope="col">Actions</TableHead>}</TableRow></TableHeader>
        <TableBody>
          <SettingsList state={query.isError ? { status: "error" } : query.data ? { status: "ready", data: query.data } : { status: "loading" }}
            label="members" renderState={(content) => <TableMessage columns={columns}>{content}</TableMessage>}>
            {(members) => members.length ? members.map((member) => (
              <TableRow key={member.id}>
                <TableCell className="font-medium">{member.name}</TableCell><TableCell>{member.email}</TableCell><TableCell>{roleLabels[member.role]}</TableCell>
                {!!roles.length && <TableCell>
                  {canManageMember(role, member.role, ownerCount) && (
                    <div className="flex gap-2">
                      <MemberDialog member={member} roles={roles} disabled={change.isPending}
                        save={({ role }) => change.mutateAsync({ type: "role", member, role })} />
                      <SettingsConfirmation action="Remove" title="Remove member" description={`${member.name} will lose access to this workspace.`}
                        disabled={change.isPending} onConfirm={() => change.mutateAsync({ type: "remove", member })} destructive />
                    </div>
                  )}
                </TableCell>}
              </TableRow>
            )) : <TableMessage columns={columns}>No members to show.</TableMessage>}
          </SettingsList>
        </TableBody>
      </SettingsTable>
      {query.isError && <Button size="sm" variant="outline" onClick={() => void query.refetch()}>Try again</Button>}
    </section>
  );
}

export function WorkspaceInvitations() {
  const { role } = useWorkspace();
  const roles = managedRoles(role);
  const [index, setIndex] = useState(0);
  const query = useWorkspaceInvitations(index, !!roles.length);
  const change = useWorkspaceManagement();
  const page = query.data;
  return (
    <section className="space-y-4" aria-labelledby="workspace-invitations-heading">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="workspace-invitations-heading" className="text-lg font-semibold">Invitations</h2>
        {!!roles.length && <MemberDialog roles={roles} disabled={change.isPending} save={(values) => change.mutateAsync({ type: "invite", ...values })} />}
      </div>
      {!roles.length ? <p className="text-sm text-muted-foreground">Only workspace owners and admins can manage invitations.</p> : (
        <>
          <SettingsTable>
            <TableHeader><TableRow><TableHead scope="col">Email</TableHead><TableHead scope="col">Role</TableHead><TableHead scope="col">Status</TableHead><TableHead scope="col">Expires</TableHead><TableHead scope="col">Actions</TableHead></TableRow></TableHeader>
            <TableBody>
              <SettingsList state={query.isError ? { status: "error" } : page ? { status: "ready", data: page } : { status: "loading" }}
                label="invitations" renderState={(content) => <TableMessage columns={5}>{content}</TableMessage>}>
                {({ items }) => {
                  const visible = items.filter((item) => roles.includes(item.role));
                  return visible.length ? visible.map((item) => (
                    <TableRow key={item.id}>
                      <TableCell>{item.email}</TableCell><TableCell>{roleLabels[item.role]}</TableCell><TableCell>{statuses[item.status]}</TableCell>
                      <TableCell><time dateTime={item.expiresAt}>{new Date(item.expiresAt).toLocaleDateString()}</time></TableCell>
                      <TableCell><div className="flex gap-2">
                        {(item.status === "PENDING" || item.status === "EXPIRED") && <SettingsConfirmation action="Resend" title="Resend invitation"
                          description={`Send a new invitation to ${item.email}. The previous link will stop working.`}
                          disabled={change.isPending} onConfirm={() => change.mutateAsync({ type: "resend", invitationId: item.id })} />}
                        {item.status === "PENDING" && <SettingsConfirmation action="Revoke" title="Revoke invitation"
                          description={`The invitation for ${item.email} will stop working.`}
                          disabled={change.isPending} onConfirm={() => change.mutateAsync({ type: "revoke", invitationId: item.id })} destructive />}
                      </div></TableCell>
                    </TableRow>
                  )) : <TableMessage columns={5}>No invitations to show.</TableMessage>;
                }}
              </SettingsList>
            </TableBody>
          </SettingsTable>
          {query.isError && <Button size="sm" variant="outline" onClick={() => void query.refetch()}>Try again</Button>}
          <Pagination aria-label="Invitation pages" className="justify-end">
            <PaginationContent className="flex-wrap gap-2">
              <PaginationItem><Button variant="outline" size="sm" disabled={index === 0 || query.isFetching} onClick={() => setIndex(index - 1)}>Previous</Button></PaginationItem>
              <PaginationItem><span className="px-2 text-sm text-muted-foreground">Page {index + 1}</span></PaginationItem>
              <PaginationItem><Button variant="outline" size="sm" disabled={!page?.hasNext || query.isFetching || index >= 1_000_000} onClick={() => setIndex(index + 1)}>Next</Button></PaginationItem>
            </PaginationContent>
          </Pagination>
        </>
      )}
    </section>
  );
}
