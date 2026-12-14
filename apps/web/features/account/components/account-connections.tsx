"use client";

import { useId, useRef, useState, type FormEvent } from "react";
import { zodResolver } from "@hookform/resolvers/zod";
import { useForm } from "react-hook-form";
import { z } from "zod";
import { SettingsSection } from "@/components/layouts/settings/settings-section";
import { Button } from "@/components/ui/button";
import { Dialog, DialogClose, DialogDescription, DialogTitle, DialogTrigger } from "@/components/ui/dialog";
import { SettingsDialogContent, SettingsDialogFooter, SettingsDialogHeader } from "@/components/layouts/settings/settings-dialog";
import { Field, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { SettingsList } from "@/components/layouts/settings/settings-controls";
import { apiConfig } from "@/config/api";
import { toApiError } from "@/lib/api/errors";
import { reauthenticatePassword, startProviderLink, startProviderReauthentication, unlinkConnection, type AccountMethod, type Provider } from "../api/connections";
import { hasConnectionProof, openConnectionProvider, takeConnectionProof } from "../oauth-flow";
import { useAccountConnections } from "../hooks/use-account-management";

const providers = [{ id: "google", name: "Google" }, { id: "github", name: "GitHub" }] as const;
const passwordForm = z.object({
  password: z.string().min(1, "Enter your current password.")
    .refine((value) => new TextEncoder().encode(value).length <= 72, "Enter a shorter password."),
});

function ConfirmConnection({ provider, name, connection, methods }: {
  provider: Provider; name: string; connection?: AccountMethod; methods: AccountMethod[];
}) {
  const passwordId = useId();
  const [busy, setBusy] = useState(false);
  const lock = useRef(false);
  const [open, setOpen] = useState(false);
  const [fresh, setFresh] = useState(false);
  const { register, handleSubmit, setError, reset, clearErrors, formState: { errors } } = useForm({
    resolver: zodResolver(passwordForm), defaultValues: { password: "" },
  });
  const signInMethods = methods.filter(({ usable }) => usable);
  const passwordAvailable = signInMethods.some(({ provider }) => provider === "credential");
  const action = connection ? "Unlink" : "Link";

  async function run(task: () => Promise<void>) {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    clearErrors("root");
    try { await task(); }
    catch (failure) { setError("root", { message: toApiError(failure).message }); }
    finally { lock.current = false; setBusy(false); }
  }

  async function complete(proof: string) {
    if (connection) {
      await unlinkConnection(connection.id, proof);
      setOpen(false);
    } else {
      const url = await startProviderLink(provider, proof);
      openConnectionProvider(url, "link");
    }
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (lock.current) return;
    if (fresh) {
      void run(async () => {
        const proof = takeConnectionProof();
        setFresh(false);
        if (proof) await complete(proof);
        else setError("root", { message: "Confirm your identity again to continue." });
      });
      return;
    }
    if (!passwordAvailable) return;
    void handleSubmit(({ password }) => run(async () => {
      try {
        const proof = await reauthenticatePassword(password).catch((error) => {
          if (toApiError(error).status === 403) {
            setError("password", { message: "Check your current password and try again." });
            return null;
          }
          throw error;
        });
        if (proof) await complete(proof.reauthenticationToken);
      } finally { reset({ password: "" }, { keepErrors: true }); }
    }))(event);
  }

  return (
    <Dialog open={open} onOpenChange={(next) => {
      if (lock.current) return;
      setOpen(next);
      if (next) { reset(); setFresh(hasConnectionProof()); }
    }}>
      <DialogTrigger render={<Button className="h-10 px-4" variant="outline" />}>{action} {name}</DialogTrigger>
      <SettingsDialogContent>
        <SettingsDialogHeader>
          <DialogTitle>{fresh ? `${action} ${name}` : "Confirm it’s you"}</DialogTitle>
          <DialogDescription>
            {connection ? "Unlinking signs you out on all devices." : `Confirm your identity to link ${name}.`}
          </DialogDescription>
        </SettingsDialogHeader>
        <form className="space-y-5" onSubmit={submit} noValidate>
          {!fresh && passwordAvailable && <Field data-invalid={!!errors.password}>
            <FieldLabel htmlFor={passwordId}>Current password</FieldLabel>
            <Input {...register("password")} id={passwordId} type="password" autoComplete="current-password" disabled={busy}
              aria-invalid={!!errors.password} aria-describedby={errors.password ? passwordId + "-error" : undefined} />
            {errors.password && <FieldError id={passwordId + "-error"}>{errors.password.message}</FieldError>}
          </Field>}
          {!fresh && signInMethods.map((method) => method.provider === "credential" ? null : (
            <Button key={method.id} type="button" variant="outline" disabled={busy || !apiConfig.oauth[method.provider]}
              onClick={() => {
                if (method.provider === "credential") return;
                const linkedProvider = method.provider;
                void run(async () => openConnectionProvider(await startProviderReauthentication(linkedProvider), "reauth"));
              }}>
              Confirm with {method.provider === "google" ? "Google" : "GitHub"}
            </Button>
          ))}
          {errors.root && <FieldError role="alert">{errors.root.message}</FieldError>}
          <SettingsDialogFooter>
            <DialogClose disabled={busy} render={<Button variant="outline" />}>Cancel</DialogClose>
            <Button type="submit" disabled={busy || (!fresh && !passwordAvailable)} variant={connection ? "destructive" : "default"}>
              {busy ? "Please wait…" : `${action} ${name}`}
            </Button>
          </SettingsDialogFooter>
        </form>
      </SettingsDialogContent>
    </Dialog>
  );
}

export function AccountConnections() {
  const query = useAccountConnections();
  return (
    <SettingsSection id="account-connections-heading" title="Connected accounts">
      <SettingsList label="connections" state={query.isError ? { status: "error" } : query.data
        ? { status: "ready", data: query.data } : { status: "loading" }}>
        {(methods) => <ul className="divide-y divide-border border-y border-border">
          {providers.map(({ id, name }) => {
            const method = methods.find(({ provider }) => provider === id);
            const lastMethod = method?.usable && !methods.some(({ id, usable }) => id !== method.id && usable);
            const canConfirm = methods.some(({ usable, provider }) => usable &&
              (provider === "credential" || apiConfig.oauth[provider]));
            return (
              <li key={id} className="flex flex-wrap items-center justify-between gap-3 py-3 text-sm">
                <div><p className="font-medium">{name}</p>
                  <p className="text-muted-foreground">{method ? method.usable ? "Connected" : "Linked, unavailable for sign-in" : "Not connected"}</p>
                </div>
                {lastMethod ? <span className="text-muted-foreground">Keep at least one sign-in method.</span>
                  : canConfirm && (method || apiConfig.oauth[id])
                    ? <ConfirmConnection provider={id} name={name} connection={method} methods={methods} />
                    : <Button size="sm" variant="outline" disabled>{method ? "Unlink" : "Link"} {name}</Button>}
              </li>
            );
          })}
        </ul>}
      </SettingsList>
      {query.isError && <Button className="mt-4" variant="outline" size="sm" onClick={() => void query.refetch()}>Try again</Button>}
    </SettingsSection>
  );
}
