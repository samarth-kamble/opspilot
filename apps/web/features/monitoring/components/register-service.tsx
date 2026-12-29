"use client";

import Link from "next/link";
import { useRef, useState, type FormEvent, type RefObject } from "react";
import { Plus } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import {
  Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle, DialogTrigger,
} from "@/components/ui/dialog";
import { assertApiScope } from "@/lib/api/client";
import { ApiError, SessionScopeError, toApiError } from "@/lib/api/errors";
import { useMonitoringMutation } from "../hooks/use-monitoring";
import { healthConfigurationSchema, healthDefaults, serviceDetailsSchema } from "../schemas/service";
import { registrationFlow } from "../registration";
import type { Service } from "../types/contracts";
import { HealthConfigurationFields, ServiceFields, useHealthForm, useServiceForm } from "./service-fields";

export function RegisterService({ basePath, onRecover, variant = "default" }: {
  basePath: string;
  onRecover?: (slug: string) => void;
  variant?: "default" | "outline";
}) {
  const title = useRef<HTMLHeadingElement>(null);
  const lockedRef = useRef(false);
  const [open, setOpen] = useState(false);

  return (
    <Dialog open={open} onOpenChange={(next) => { if (!lockedRef.current) setOpen(next); }}>
      <DialogTrigger render={<Button variant={variant} className="h-9 px-3.5" />}>
        <Plus aria-hidden="true" /> Register service
      </DialogTrigger>
      <DialogContent initialFocus={title}
        className="grid max-h-[calc(100dvh-2rem)] grid-rows-[auto_minmax(0,1fr)] gap-0 overflow-hidden border border-border p-0 ring-0 sm:max-w-2xl lg:max-w-5xl [&>[data-slot=dialog-close]]:top-4 [&>[data-slot=dialog-close]]:right-4 [&>[data-slot=dialog-close]]:size-9">
        <DialogHeader className="border-b border-border px-5 py-4 pr-14 sm:px-6 sm:py-5 sm:pr-14">
          <DialogTitle ref={title} tabIndex={-1} className="text-xl leading-tight font-semibold outline-none">Register service</DialogTitle>
          <DialogDescription className="sr-only">Enter service details and configure its health check.</DialogDescription>
        </DialogHeader>
        {open && <RegistrationForm basePath={basePath} lockedRef={lockedRef} close={() => setOpen(false)} onRecover={onRecover} />}
      </DialogContent>
    </Dialog>
  );
}

function RegistrationForm({ basePath, lockedRef, close, onRecover }: {
  basePath: string; lockedRef: RefObject<boolean>; close: () => void; onRecover?: (slug: string) => void;
}) {
  const { scope, mutateAsync } = useMonitoringMutation();
  const details = useServiceForm({ name: "", slug: "", baseUrl: "", description: "" });
  const check = useHealthForm(healthDefaults);
  const [saved, setSaved] = useState<Service>();
  const [uncertain, setUncertain] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [register] = useState(() => registrationFlow(
    async (values) => {
      const service = await mutateAsync({ kind: "register", values });
      assertApiScope(scope.auth);
      if (!service) throw new Error("Missing service response.");
      setSaved(service);
      return service;
    },
    (id, values) => mutateAsync({ kind: "configure", id, values }),
    () => assertApiScope(scope.auth),
  ));

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (lockedRef.current || uncertain) return;
    lockedRef.current = true;
    setBusy(true);
    setError("");
    try {
      const [detailsValid, checkValid] = await Promise.all([saved ? true : details.trigger(), check.trigger()]);
      if (!detailsValid || !checkValid) return;
      const values = serviceDetailsSchema.parse(details.getValues());
      const result = await register(values, healthConfigurationSchema.parse(check.getValues()));
      assertApiScope(scope.auth);
      switch (result.kind) {
        case "complete":
          toast.success("Service registered.", { id: `monitoring-register-${result.service.id}` });
          close();
          break;
        case "partial":
          setError("The service was registered, but its health check wasn’t saved. " + toApiError(result.error).message);
          break;
        case "uncertain":
          setUncertain(values.slug);
          setError("We couldn’t confirm registration. Check the services list before trying to register this service again.");
          break;
        case "rejected": {
          const problem = toApiError(result.error);
          if (problem.fields.slug) details.setError("slug", { message: problem.fields.slug });
          else setError(problem.status === 403 ? "You don’t have permission to register services." : problem.message);
          break;
        }
      }
    } catch (failure) {
      if (!(failure instanceof SessionScopeError)) setError(failure instanceof ApiError ? failure.message : "Check the form and try again.");
    } finally {
      lockedRef.current = false;
      setBusy(false);
    }
  }

  return (
    <form noValidate onSubmit={submit} className="grid min-h-0 grid-rows-[minmax(0,1fr)_auto]">
      <div className="min-h-0 overflow-y-auto overscroll-contain">
        <div className="grid divide-y divide-border lg:grid-cols-2 lg:divide-x lg:divide-y-0">
          <section aria-labelledby="registration-details" className="min-w-0 space-y-4 p-5 sm:p-6">
            <h3 id="registration-details" className="text-base font-semibold">Service details</h3>
            <ServiceFields label="Service details" form={details} disabled={busy || !!saved || !!uncertain} generateSlug />
          </section>
          <section aria-labelledby="registration-check" className="min-w-0 space-y-4 p-5 sm:p-6">
            <h3 id="registration-check" className="text-base font-semibold">Health check configuration</h3>
            <HealthConfigurationFields label="Health check configuration" form={check} disabled={busy || !!uncertain} />
          </section>
        </div>
      </div>
      <div>
        {error && <p role="alert" className="border-t border-border px-5 py-3 text-sm text-critical sm:px-6">{error}</p>}
        <DialogFooter className="m-0 flex-row flex-wrap justify-end gap-2 border-border bg-muted/50 px-5 py-3 sm:px-6 [&>*]:min-h-10">
          <Button type="button" variant="outline" disabled={busy} onClick={close}>Cancel</Button>
          {saved && !busy && <Button variant="outline" nativeButton={false}
            render={<Link href={`${basePath}/${saved.id}/settings`} onClick={close} />}>Open service settings</Button>}
          {uncertain
            ? <Button type="button" onClick={() => { onRecover?.(uncertain); close(); }}>Check services</Button>
            : <Button type="submit" disabled={busy}>{busy ? "Saving…" : saved ? "Retry health check" : "Register service"}</Button>}
        </DialogFooter>
      </div>
    </form>
  );
}
