"use client";

import { useState, type FormEvent } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { emailError } from "../schemas/validation";
import { AuthLink } from "./auth-navigation";
import { AuthMessage } from "./auth-message";
import { AuthScreen } from "./auth-screen";
import { PreviewStateSelect } from "./preview-state-select";

type View = "inbox" | "verified" | "error";
const content = {
  inbox: { title: "Check your inbox", description: "Use the verification link in your email to confirm your address.", icon: "mail" },
  verified: { title: "Email verified", description: "Success state preview. Email verification has not actually been performed.", icon: "success" },
  error: { title: "This link cannot be used", description: "The verification link may have expired or already been used. Request a new link below.", icon: "error" },
} as const;

export function VerificationScreen() {
  const [view, setView] = useState<View>("inbox");
  const [error, setError] = useState<string>();
  const [requested, setRequested] = useState(false);
  function resend(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const input = event.currentTarget.elements.namedItem("email") as HTMLInputElement;
    const issue = emailError(input.value);
    setError(issue); setRequested(!issue);
    if (issue) input.focus();
  }
  return (
    <AuthScreen {...content[view]} footer={<AuthLink href="/login" className="font-medium text-primary underline-offset-4 hover:underline">Back to log in</AuthLink>}>
      <p className="text-center text-xs leading-5 text-muted-foreground">UI preview only. No verification link is read or consumed, and no email is sent.</p>
      {view !== "verified" ? (
        <form onSubmit={resend} noValidate className="space-y-4" aria-label="Resend verification link">
          <div className="space-y-2">
            <Label htmlFor="verification-email">Email address</Label>
            <Input id="verification-email" name="email" type="email" autoComplete="email" required maxLength={255} placeholder="you@example.com" className="h-11" aria-invalid={!!error} aria-describedby={error ? "verification-email-error" : undefined} />
            {error && <p role="alert" id="verification-email-error" className="text-xs text-critical">{error}</p>}
          </div>
          <Button type="submit" variant="outline" className="h-11 w-full">Resend verification link</Button>
          {requested && <AuthMessage>Resend is not connected. No verification email was sent.</AuthMessage>}
        </form>
      ) : <AuthMessage>This previews the confirmation design only. Your account status has not changed.</AuthMessage>}
      <PreviewStateSelect value={view} onChange={(next) => { setView(next); setError(undefined); setRequested(false); }} options={[{ value: "inbox", label: "Check inbox" }, { value: "verified", label: "Verified" }, { value: "error", label: "Invalid link" }]} />
    </AuthScreen>
  );
}
