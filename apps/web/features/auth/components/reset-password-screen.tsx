"use client";

import { useState } from "react";
import { Button } from "@/components/ui/button";
import { AuthLink } from "./auth-navigation";
import { AuthScreen } from "./auth-screen";
import { CredentialForm } from "./credential-form";
import { PreviewStateSelect } from "./preview-state-select";

export function ResetPasswordScreen() {
  const [view, setView] = useState<"form" | "expired">("form");
  return (
    <AuthScreen
      title={view === "form" ? "Choose a new password" : "This reset link has expired"}
      description={view === "form" ? "Choose a strong password that you do not use elsewhere." : "Request a new link to reset your password. Your existing password has not changed."}
      icon={view === "form" ? "lock" : "error"}
      footer={<AuthLink href="/login" className="font-medium text-primary underline-offset-4 hover:underline">Back to log in</AuthLink>}
    >
      {view === "form" ? <CredentialForm kind="reset-password" /> : <div className="space-y-5 text-center">
        <p className="text-xs leading-5 text-muted-foreground">Expired-link UI preview only. No reset token has been inspected.</p>
        <Button nativeButton={false} render={<AuthLink href="/forgot-password" />} className="h-11 w-full">Request a new reset link</Button>
      </div>}
      <PreviewStateSelect value={view} onChange={setView} options={[{ value: "form", label: "Reset form" }, { value: "expired", label: "Expired link" }]} />
    </AuthScreen>
  );
}
