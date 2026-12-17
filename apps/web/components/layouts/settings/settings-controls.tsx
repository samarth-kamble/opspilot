"use client";

import { useRef, useState, type ReactNode } from "react";
import { toApiError } from "@/lib/api/errors";
import {
  AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent, AlertDialogDescription,
  AlertDialogFooter, AlertDialogHeader, AlertDialogTitle, AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Spinner } from "@/components/ui/spinner";
import { Table } from "@/components/ui/table";
import { settingsDialogActions, settingsDialogFrame } from "./settings-dialog";

export type SettingsData<T> =
  | { status: "unavailable" | "loading" }
  | { status: "error"; message?: string; retry?: () => void }
  | { status: "ready"; data: T };

export function SettingsTable({ children }: { children: ReactNode }) {
  return (
    <div className="min-w-0 rounded-xl border border-border bg-card text-card-foreground">
      <Table className="[&_th]:bg-muted/50 [&_th]:px-4 [&_td]:px-4 [&_td]:py-3">{children}</Table>
    </div>
  );
}

export function SettingsList<T>({ state, label, children, renderState = (content) => content }: {
  state: SettingsData<T>;
  label: string;
  children: (data: T) => ReactNode;
  renderState?: (content: ReactNode) => ReactNode;
}) {
  if (state.status === "ready") return children(state.data);
  if (state.status === "loading") return renderState(
    <p role="status" className="flex items-center gap-2 text-sm text-muted-foreground">
      <Spinner aria-hidden="true" /> Loading {label}…
    </p>
  );
  if (state.status === "error") return renderState(
    <div className="space-y-2">
      <p role="alert" className="text-sm text-critical">{state.message ?? `Couldn’t load ${label}.`}</p>
      {state.retry && <Button type="button" variant="outline" onClick={state.retry}>Try again</Button>}
    </div>,
  );
  return renderState(<p className="text-sm text-muted-foreground">The {label} list isn’t available yet.</p>);
}

export function SettingsConfirmation({ action, title, description, destructive = false, onConfirm, disabled }: {
  action: string;
  title?: string;
  description: string;
  destructive?: boolean;
  onConfirm?: () => Promise<unknown>;
  disabled?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const lock = useRef(false);
  async function confirm() {
    if (lock.current || disabled || !onConfirm) return;
    lock.current = true;
    setBusy(true);
    setError("");
    try {
      await onConfirm();
      setOpen(false);
    } catch (failure) {
      setError(toApiError(failure).message);
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }
  return (
    <AlertDialog open={open} onOpenChange={(value) => {
      if (lock.current) return;
      setOpen(value);
      if (value) setError("");
    }}>
      <AlertDialogTrigger disabled={disabled} render={<Button variant="outline" className={cn("h-10 px-4", destructive && "text-critical hover:text-critical")} />}>{action}</AlertDialogTrigger>
      <AlertDialogContent className={settingsDialogFrame + " w-[calc(100%-2rem)] data-[size=default]:max-w-md data-[size=default]:sm:max-w-md"}>
        <AlertDialogHeader className="place-items-start gap-2 text-left">
          <AlertDialogTitle>{title ?? action}</AlertDialogTitle>
          <AlertDialogDescription>{description}</AlertDialogDescription>
        </AlertDialogHeader>
        {error && <p role="alert" className="text-sm text-critical">{error}</p>}
        {!onConfirm && <p className="text-sm text-muted-foreground">This action isn’t available yet.</p>}
        <AlertDialogFooter className={settingsDialogActions}>
          <AlertDialogCancel disabled={busy}>Cancel</AlertDialogCancel>
          <AlertDialogAction disabled={busy || disabled || !onConfirm} onClick={() => void confirm()} variant={destructive ? "destructive" : "default"}>
            {busy ? "Please wait…" : action}
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
